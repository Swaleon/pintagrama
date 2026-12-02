"""Basic Pitch network as a pipe worker for the Kotlin bench runner (BenchCli).

Protocol on stdin/stdout, little-endian float32: the runner sends one window of 43844 samples, the worker answers
with the note activations then the onset activations, 172 frames x 88 pitches each. Closing stdin ends the worker.
"""
import sys

import numpy as np
from ai_edge_litert.interpreter import Interpreter

WINDOW = 43844


def main(model_path: str) -> None:
    it = Interpreter(model_path=model_path)
    it.allocate_tensors()
    inp = it.get_input_details()[0]["index"]
    outs = {d["name"].split(":")[-1]: d["index"] for d in it.get_output_details()}   # '0' contour, '1' note, '2' onset
    stdin, stdout = sys.stdin.buffer, sys.stdout.buffer
    size = WINDOW * 4
    while True:
        raw = stdin.read(size)
        if len(raw) < size:
            return
        window = np.frombuffer(raw, dtype="<f4").reshape(1, WINDOW, 1)
        it.set_tensor(inp, window)
        it.invoke()
        note = it.get_tensor(outs["1"])[0].astype("<f4")
        onset = it.get_tensor(outs["2"])[0].astype("<f4")
        stdout.write(note.tobytes())
        stdout.write(onset.tobytes())
        stdout.flush()


if __name__ == "__main__":
    main(sys.argv[1])
