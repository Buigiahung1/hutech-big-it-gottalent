"""Export only the two UTH architectures. No download, training or Android writes.

The embedding table is row-wise int8 and ONNX Runtime dynamically quantizes
the dense projections. Attention, normalization and the returned spam logit
stay floating point. QR uses integer kernels throughout, including the I/O.
"""

from copy import deepcopy
import json
from pathlib import Path
from tempfile import TemporaryDirectory

import cv2
import numpy as np
import torch
from torch import nn

TOKENIZER = {"format": "uth-hash-v1", "vocab_size": 4096, "max_length": 48}
FILES = ("scam_nlp.onnx", "tokenizer.json", "qr_yolo.tflite")


class _Embedding(nn.Module):
    """Lookup before dequantization: never expand all 4096 rows at inference."""

    def __init__(self, weights):
        super().__init__()
        scale = weights.abs().amax(dim=1, keepdim=True).clamp_min(1e-8) / 127
        self.register_buffer("values", (weights / scale).round().clamp(-127, 127).to(torch.int8))
        self.register_buffer("scale", scale)

    def forward(self, ids):
        return self.values[ids].float() * self.scale[ids]


def _onnx(model, path):
    import onnx
    from onnxruntime.quantization import QuantType, quantize_dynamic

    model = deepcopy(model).cpu().eval()
    if tuple(model.tok.weight.shape) != (4096, 16) or tuple(model.pos.weight.shape) != (48, 16):
        raise ValueError("not the audited UTH Transformer")
    model.tok = _Embedding(model.tok.weight.detach())
    example = torch.zeros((1, 48), dtype=torch.int64)
    example[0, 0] = 3
    with TemporaryDirectory(dir=path.parent) as temp:
        source = Path(temp) / "input.onnx"
        torch.onnx.export(
            model,
            example,
            source,
            opset_version=17,
            dynamo=False,
            input_names=["ids"],
            output_names=["logit"],
        )
        quantize_dynamic(
            source,
            path,
            op_types_to_quantize=["MatMul", "Gemm"],
            weight_type=QuantType.QInt8,
            per_channel=True,
        )
    graph = onnx.load(path, load_external_data=False)
    onnx.checker.check_model(graph)
    if any(t.external_data for t in graph.graph.initializer):
        raise ValueError("ONNX must be self-contained")
    if not any(n.op_type == "MatMulInteger" for n in graph.graph.node):
        raise ValueError("no quantized ONNX projections")
    if not any(
        t.data_type == onnx.TensorProto.INT8 and list(t.dims) == [4096, 16]
        for t in graph.graph.initializer
    ):
        raise ValueError("embedding not exported as int8")


def calibration(train_rows):
    """Select a deterministic, bounded subsample of the caller's train split."""
    paths = []
    for row in train_rows:
        if row["kind"] != "qr":
            continue
        if any(row.get(k, "train") != "train" for k in ("part", "split")):
            raise ValueError("non-training calibration row")
        paths.append(Path(row["image"]))
    if not paths:
        raise ValueError("no QR training rows for calibration")
    images = []
    for i in np.linspace(0, len(paths) - 1, min(192, len(paths)), dtype=int):
        image = cv2.imread(str(paths[i]), cv2.IMREAD_GRAYSCALE)
        if image is None or image.shape != (128, 128):
            raise ValueError("QR training inputs must be 128x128 grayscale")
        images.append(image)
    return torch.from_numpy(np.stack(images)[:, None]).float() / 255


def activation(values):
    lo, hi = min(float(values.min()), 0.0), max(float(values.max()), 0.0)
    if not np.isfinite([lo, hi]).all():
        raise ValueError("non-finite calibration result")
    scale = max(hi - lo, 1e-8) / 255
    return scale, int(np.clip(round(-128 - lo / scale), -128, 127))


def _tflite(model, inputs, path, *, half=False):
    """Fold batchnorm and encode the six conv layers with LiteRT's schema."""
    import flatbuffers
    from ai_edge_litert import schema_py_generated as s

    net = deepcopy(model).cpu().eval()
    if len(net) != 16:
        raise ValueError("expected UTH QR proposal network")
    graph, buf = s.SubGraphT(), s.ModelT()
    graph.name, graph.tensors, graph.operators = "qr_proposals", [], []
    buf.version, buf.buffers, buf.subgraphs, buf.operatorCodes = 3, [s.BufferT()], [graph], []
    for code, version in ((s.BuiltinOperator.PAD, 2), (s.BuiltinOperator.CONV_2D, 3)):
        op = s.OperatorCodeT()
        op.builtinCode = op.deprecatedBuiltinCode = code
        op.version = version
        buf.operatorCodes.append(op)

    if half:
        for code in buf.operatorCodes:
            code.version = 1
        deq = s.OperatorCodeT()
        deq.builtinCode = deq.deprecatedBuiltinCode = s.BuiltinOperator.DEQUANTIZE
        deq.version = 2
        buf.operatorCodes.append(deq)

    def tensor(name, shape, quant=None, data=None, dtype=s.TensorType.INT8):
        item = s.TensorT()
        item.name, item.shape, item.type, item.hasRank = name, list(shape), dtype, True
        if half and dtype == s.TensorType.INT8:
            item.type, quant = s.TensorType.FLOAT32, None
        if quant is not None:
            q = s.QuantizationParametersT()
            q.scale = np.atleast_1d(quant[0]).astype(np.float32)
            q.zeroPoint = np.atleast_1d(quant[1]).astype(np.int64)
            q.quantizedDimension = 0
            item.quantization = q
        if data is not None:
            storage = s.BufferT()
            storage.data = np.frombuffer(data.tobytes(), dtype=np.uint8)
            item.buffer = len(buf.buffers)
            buf.buffers.append(storage)
        graph.tensors.append(item)
        return len(graph.tensors) - 1

    def op(index, sources, dest, opt_type, opts):
        node = s.OperatorT()
        node.opcodeIndex, node.inputs, node.outputs = index, sources, [dest]
        node.builtinOptionsType, node.builtinOptions = opt_type, opts
        graph.operators.append(node)

    quant = (1.0 / 255, -128)
    x = tensor("gray", (1, 128, 128, 1), quant)
    graph.inputs = [x]
    for idx in range(0, 16, 3):
        rectified = idx < 15
        conv = net[idx]
        if rectified:
            conv = torch.nn.utils.fusion.fuse_conv_bn_eval(conv, net[idx + 1])
        stride, kernel = conv.stride[0], conv.kernel_size[0]
        if (stride, kernel) != ((2 if idx < 12 else 1), (3 if rectified else 1)):
            raise ValueError("unexpected QR convolution")
        _, channels, height, width = inputs.shape
        if stride == 2:
            # TF SAME places the single extra pixel on bottom/right. PyTorch
            # samples the opposite phase; explicitly pad top/left then VALID.
            pads = np.array([[0, 0], [1, 0], [1, 0], [0, 0]], dtype="<i4")
            p = tensor(f"padding_{idx}", pads.shape, data=pads, dtype=s.TensorType.INT32)
            padded = tensor(f"padded_{idx}", (1, height + 1, width + 1, channels), quant)
            op(0, [x, p], padded, s.BuiltinOptions.PadOptions, s.PadOptionsT())
            x = padded
        weight = conv.weight.detach().numpy().transpose(0, 2, 3, 1)
        if half:
            def constant(name, array):
                data = array.astype("<f2")
                if not np.isfinite(data).all():
                    raise ValueError("FP16 overflow")
                source = tensor(name + "_half", data.shape, data=data, dtype=s.TensorType.FLOAT16)
                dest = tensor(name, data.shape)
                op(2, [source], dest, s.BuiltinOptions.DequantizeOptions, s.DequantizeOptionsT())
                return dest
            w = constant(f"filter_{idx}", weight)
            b = constant(f"bias_{idx}", conv.bias.detach().numpy())
        else:
            scale = np.maximum(np.max(np.abs(weight), axis=(1, 2, 3)), 1.0e-8) / 127
            w8 = np.clip(np.rint(weight / scale[:, None, None, None]), -127, 127).astype(np.int8)
            zero = np.zeros(len(scale), np.int64)
            w = tensor(f"filter_{idx}", weight.shape, (scale, zero), w8)
            bscale = scale * np.float32(quant[0])
            bias = np.rint(conv.bias.detach().numpy().astype(np.float64) / bscale)
            if not np.isfinite(bias).all() or np.any(np.abs(bias) > 2147483647):
                raise ValueError("bias outside int32 range")
            b = tensor(
                f"bias_{idx}", bias.shape, (bscale, zero), bias.astype("<i4"), s.TensorType.INT32
            )
        inputs = conv(inputs)
        if rectified:
            inputs = inputs.relu()
        quant = activation(inputs)
        _, channels, h, w_out = inputs.shape
        y = tensor(f"relu_{idx}" if rectified else "proposals", (1, h, w_out, channels), quant)
        opts = s.Conv2DOptionsT()
        opts.strideH = opts.strideW = stride
        opts.padding = s.Padding.VALID if stride == 2 else s.Padding.SAME
        opts.fusedActivationFunction = (
            s.ActivationFunctionType.RELU if rectified else s.ActivationFunctionType.NONE
        )
        op(1, [x, w, b], y, s.BuiltinOptions.Conv2DOptions, opts)
        x = y
    graph.outputs = [x]
    builder = flatbuffers.Builder(16384)
    builder.Finish(buf.Pack(builder), file_identifier=b"TFL3")
    path.write_bytes(builder.Output())


@torch.no_grad()
def export(sms_model, qr_model, train_rows, out):
    """Export into a fresh staging area only. No access to test or validation."""
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    if any((out / name).exists() for name in FILES):
        raise FileExistsError("preserving previously exported models")
    inputs = calibration(train_rows)
    with TemporaryDirectory(dir=out) as temp:
        stage = Path(temp)
        _onnx(sms_model, stage / FILES[0])
        (stage / FILES[1]).write_text(json.dumps(TOKENIZER, sort_keys=True), encoding="utf8")
        _tflite(qr_model, inputs, stage / FILES[2])
        check = Exported(stage)
        check.qr(inputs[:1].numpy())
        for name in FILES:
            (stage / name).rename(out / name)


def export_text(model, out):
    """Research-only when there is no real QR calibration cohort."""
    _onnx(model, out / FILES[0])
    (out / FILES[1]).write_text(json.dumps(TOKENIZER, sort_keys=True), encoding="utf8")


class Exported:
    """Score the actual deployed formats (not the float PyTorch surrogate)."""

    def __init__(self, out, *, text_only=False):
        import onnxruntime as ort
        from ai_edge_litert.interpreter import Interpreter

        out = Path(out)
        if json.loads((out / FILES[1]).read_text(encoding="utf8")) != TOKENIZER:
            raise ValueError("wrong tokenizer")
        opts = ort.SessionOptions()
        opts.intra_op_num_threads = opts.inter_op_num_threads = 1
        self.text = ort.InferenceSession(
            str(out / FILES[0]), opts, providers=["CPUExecutionProvider"]
        )
        if text_only:
            return
        self.locator = Interpreter(model_content=(out / FILES[2]).read_bytes(), num_threads=1)
        self.locator.allocate_tensors()
        (self.source,) = self.locator.get_input_details()
        (self.target,) = self.locator.get_output_details()
        for t, shape in [(self.source, [1, 128, 128, 1]), (self.target, [1, 8, 8, 5])]:
            if (
                t["dtype"] != np.int8
                or t["shape"].tolist() != shape
                or not t["quantization"][0] > 0
            ):
                raise ValueError("wrong LiteRT signature")

    def sms(self, ids):
        ids = np.asarray(ids)
        if (
            ids.ndim != 2
            or ids.shape[1] != 48
            or ids.dtype.kind not in "iu"
            or not len(ids)
            or (np.any(ids[:, 0] != 3) or np.any(ids < 0) or np.any(ids >= 4096))
        ):
            raise ValueError("invalid UTH token sequence")
        scores = np.array(
            [self.text.run(["logit"], {"ids": x[None]})[0].item() for x in ids.astype(np.int64)],
            dtype=np.float32,
        )
        if not np.isfinite(scores).all():
            raise ValueError("non-finite ONNX score")
        return scores

    def qr(self, images):
        images = np.asarray(images)
        if (
            not len(images)
            or images.shape[1:] != (1, 128, 128)
            or not np.isfinite(images).all()
            or (images.min() < 0 or images.max() > 1)
        ):
            raise ValueError("expected normalized 128x128 grayscale images")
        si, zi = self.source["quantization"]
        so, zo = self.target["quantization"]
        rows = []
        for img in images:
            quant = np.clip(np.rint(img[..., None] / si) + zi, -128, 127).astype(np.int8)
            self.locator.set_tensor(self.source["index"], quant)
            self.locator.invoke()
            y = self.locator.get_tensor(self.target["index"]).astype(np.float32)
            rows.append((y[0] - zo) * so)
        return np.stack(rows).transpose(0, 3, 1, 2).copy()
