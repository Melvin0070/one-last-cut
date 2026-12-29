#!/usr/bin/env python3
"""Runs one .tflite on the laptop CPU for the opt-in `LocalModelPairTest`. See tools/models/README.md.

The only argument is a folder holding model.tflite. Prints the runtime version and every tensor, then waits: each "run"
line reads in0.bin, in1.bin and so on from the folder, writes out0.bin and so on, and answers "ok".
"""
import sys
from importlib.metadata import version
from pathlib import Path

import numpy as np
from ai_edge_litert.interpreter import Interpreter


def describe(tensors) -> None:
    print(len(tensors))
    for tensor in tensors:
        size = int(np.prod(tensor["shape"])) * np.dtype(tensor["dtype"]).itemsize
        print(
            tensor["name"], np.dtype(tensor["dtype"]).name, ",".join(map(str, tensor["shape"])),
            ",".join(map(str, tensor["shape_signature"])), size, sep="\t",
        )


def main() -> None:
    folder = Path(sys.argv[1])
    interpreter = Interpreter(model_path=str(folder / "model.tflite"), num_threads=1)
    interpreter.allocate_tensors()
    inputs, outputs = interpreter.get_input_details(), interpreter.get_output_details()
    print(f"ai-edge-litert {version('ai-edge-litert')}")
    describe(inputs)
    describe(outputs)
    sys.stdout.flush()
    for line in sys.stdin:
        if line.strip() != "run":
            sys.exit(f"Unknown request {line!r}")
        for i, tensor in enumerate(inputs):
            data = np.fromfile(folder / f"in{i}.bin", dtype=tensor["dtype"])
            interpreter.set_tensor(tensor["index"], data.reshape(tensor["shape"]))
        interpreter.invoke()
        for i, tensor in enumerate(outputs):
            interpreter.get_tensor(tensor["index"]).tofile(folder / f"out{i}.bin")
        print("ok", flush=True)


if __name__ == "__main__":
    main()
