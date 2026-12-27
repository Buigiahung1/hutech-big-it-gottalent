package com.uth.smsguard.platform.inbox;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/** Research-only SMS/spam model. No network, message persistence, or global mutable state. */
public final class SmsResearchModel {
    // Do not use .gz: Android's asset packager strips that suffix and gzip container.
    public static final String ASSET_NAME = "sms_research.model";
    private static final int MAX_FEATURES = 200_000;
    // Explicit Unicode separators and controls work on both ICU and the host JVM.
    private static final Pattern SPACE_RUN = Pattern.compile("[\\p{Z}\\x09-\\x0D\\x1C-\\x1F\\x85]{2,}");
    // Chosen on the grouped validation fold using masked inputs. It is not a probability.
    public static final double REVIEW_THRESHOLD = -0.15;
    private final Map<String, double[]> features;
    private final double intercept;

    public SmsResearchModel(InputStream raw) throws IOException {
        // Also close the asset if the gzip constructor rejects a truncated/corrupt header.
        try (InputStream source = raw;
             DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(source)))) {
            byte[] magic = new byte[8]; in.readFully(magic);
            if (!"UTHSMS01".equals(new String(magic, StandardCharsets.US_ASCII))) throw new IOException("Invalid SMS model");
            int count = in.readInt();
            if (count < 1 || count > MAX_FEATURES) throw new IOException("Invalid feature count");
            intercept = in.readDouble();
            if (!Double.isFinite(intercept)) throw new IOException("Invalid intercept");
            features = new HashMap<>(count * 2);
            for (int i = 0; i < count; i++) {
                int size = in.readUnsignedShort();
                if (size < 1 || size > 64) throw new IOException("Invalid feature length");
                byte[] bytes = new byte[size]; in.readFully(bytes);
                String key = new String(bytes, StandardCharsets.UTF_8);
                double idf = in.readDouble(), coefficient = in.readDouble();
                if (!Double.isFinite(idf) || !Double.isFinite(coefficient) || idf <= 0 || features.put(key, new double[]{idf, coefficient}) != null)
                    throw new IOException("Invalid model feature");
            }
            if (in.read() != -1) throw new IOException("Trailing model data");
        }
    }

    /** Convert masked digits to the dataset's placeholder; no original digits leave this method. */
    public static String prepare(String input) {
        StringBuilder masked = new StringBuilder();
        input.codePoints().forEach(c -> masked.appendCodePoint(Character.getType(c) == Character.DECIMAL_DIGIT_NUMBER ? 0x2022 : c));
        return masked.toString().replaceAll("•+", "[NUMBER]");
    }

    public double score(String input) {
        if (input == null || input.length() > 4096) throw new IllegalArgumentException("Invalid message length");
        String normalized = SPACE_RUN.matcher(prepare(input).toLowerCase(Locale.ROOT)).replaceAll(" ");
        int[] cps = normalized.codePoints().toArray();
        Map<String, Integer> counts = new HashMap<>();
        for (int n = 3; n <= 5; n++) {
            for (int i = 0; i + n <= cps.length; i++) {
                String term = new String(cps, i, n);
                if (features.containsKey(term)) counts.merge(term, 1, Integer::sum);
            }
        }
        // With no known n-grams, the SVM intercept alone is not useful evidence.
        if (counts.isEmpty()) return Double.NaN;
        double sum = 0, norm2 = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            double[] f = features.get(e.getKey());
            double weight = (1.0 + Math.log(e.getValue())) * f[0];
            sum += weight * f[1]; norm2 += weight * weight;
        }
        return intercept + (norm2 == 0 ? 0 : sum / Math.sqrt(norm2));
    }
}
