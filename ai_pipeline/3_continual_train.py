"""Stage 3. Use the coordinator even when executed directly: never bypass split checks."""

if __name__ == "__main__":
    from run_all import main

    raise SystemExit(main())
else:
    from model_training import evaluate, train

    __all__ = ["train", "evaluate"]
