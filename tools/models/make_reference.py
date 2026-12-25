"""Runs an exported MobileSAM pair on one cloth crop on the laptop CPU and saves the reference tensors.

Follows docs/plans/12-mobilesam-asset-intake.md, steps 3 and 4. Writes to a scratch directory outside the
repository; nothing it writes is approved for the APK. `--synthetic` draws a test pattern to exercise the
tool without cloth, and its output is marked as not a reference.
"""
import argparse
import hashlib
import json
from pathlib import Path
import sys

from tools.models import fixture
from tools.models.abi import IMAGE_SIZE, bind, pairing_problems
from tools.models.export_mobilesam import describe, inside_a_repository, sha256

SYNTHETIC_SEED = 20261225
SYNTHETIC_SIZE = (1400, 1000)
SYNTHETIC_BOX = (120, 90, 1280, 910)


def load_pair(pair):
    """Checks the files against their own manifest before anything is run on them."""
    manifest = json.loads((pair / "manifest.json").read_text())
    paths, problems = {}, []
    for role, entry in manifest["files"].items():
        paths[role] = pair / entry["file"]
        found = sha256(paths[role])
        if found != entry["sha256"]:
            problems.append(f"{role}: file is {found}, manifest says {entry['sha256']}")
    return manifest, paths, problems


def synthetic_crop(numpy, image_module):
    rng = numpy.random.default_rng(SYNTHETIC_SEED)
    width, height = SYNTHETIC_SIZE
    pixels = numpy.full((height, width, 3), 28.0)
    pixels[200:800, 300:1100] = (205.0, 190.0, 150.0)
    pixels += rng.normal(0.0, 4.0, pixels.shape)
    return image_module.fromarray(pixels.clip(0, 255).astype("uint8"), "RGB")


def preprocess(numpy, image_module, crop):
    fitted = fixture.fit(*crop.size)
    # Area averaging; BOX is Pillow's name for it.
    resized = numpy.asarray(crop.resize(fitted, image_module.Resampling.BOX), dtype="float32") / 255.0
    canvas = numpy.empty((IMAGE_SIZE, IMAGE_SIZE, 3), dtype="float32")
    canvas[:] = fixture.PAD_RGB
    canvas[:fitted[1], :fitted[0]] = resized
    return numpy.ascontiguousarray(canvas.transpose(2, 0, 1)[None]), fitted


def run(interpreter_class, path, inputs):
    # One thread and no delegate argument: the reference is the plain CPU path, repeatable on this laptop.
    interpreter = interpreter_class(model_path=str(path), num_threads=1)
    interpreter.allocate_tensors()
    for detail in interpreter.get_input_details():
        interpreter.set_tensor(detail["index"], inputs[detail["name"]])
    interpreter.invoke()
    outputs = {d["name"]: interpreter.get_tensor(d["index"]).copy() for d in interpreter.get_output_details()}
    return describe(interpreter.get_input_details()), describe(interpreter.get_output_details()), outputs


def run_pair(interpreter_class, manifest, paths, image, coords, labels):
    """Returns the role-named tensors of one full pass and the layout problems found on the way."""
    enc, dec = manifest["files"]["encoder"]["roles"], manifest["files"]["decoder"]["roles"]
    points = manifest["prompt"]["points"]
    enc_in, enc_out, enc_result = run(interpreter_class, paths["encoder"], {enc["image"]: image})
    embedding = enc_result[enc["image_embeddings"]]
    dec_in, dec_out, dec_result = run(interpreter_class, paths["decoder"], {
        dec["image_embeddings"]: embedding, dec["point_coords"]: coords, dec["point_labels"]: labels})
    problems = pairing_problems(enc_out, dec_in)
    # The manifest is metadata; the files' own tensors must give the same roles (plan 12, step 2).
    for role, listing, recorded in (("encoder", (enc_in, enc_out), enc), ("decoder", (dec_in, dec_out), dec)):
        roles, found = bind(role, *listing, points)
        problems += [f"{role}: {p}" for p in found]
        if not found and roles != recorded:
            problems.append(f"{role}: file binds as {roles}, manifest says {recorded}")
    tensors = {"image": image, "image_embeddings": embedding, "point_coords": coords, "point_labels": labels,
               "masks": dec_result[dec["masks"]], "scores": dec_result[dec["scores"]]}
    return tensors, problems


def flat(array):
    return array.ravel().tolist()


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pair", type=Path, required=True, help="directory holding the export's manifest.json")
    parser.add_argument("--out", type=Path, required=True, help="scratch directory outside any repository")
    parser.add_argument("--crop", type=Path, help="rectified cloth crop, cleared for retention and sharing")
    parser.add_argument("--box", type=float, nargs=4, metavar=("X0", "Y0", "X1", "Y1"),
                        help="prompt box in crop pixels, top-left then bottom-right")
    parser.add_argument("--provenance", type=Path, help=f"JSON with {', '.join(fixture.CROP_FIELDS)}")
    parser.add_argument("--synthetic", action="store_true", help="use a drawn pattern; the output is not a reference")
    args = parser.parse_args()

    real = (args.crop, args.box, args.provenance)
    if args.synthetic == any(v is not None for v in real) or (not args.synthetic and not all(real)):
        sys.exit("refused: give --crop, --box and --provenance together, or --synthetic alone")
    if inside_a_repository(args.out.resolve()):
        sys.exit("refused: --out is inside a git repository; fixtures stay in scratch until approved")
    manifest, paths, problems = load_pair(args.pair)
    if problems:
        sys.exit("refused:\n  " + "\n  ".join(problems))

    import ai_edge_litert
    from ai_edge_litert.interpreter import Interpreter
    import numpy
    import PIL
    from PIL import Image

    if args.synthetic:
        crop, box = synthetic_crop(numpy, Image), SYNTHETIC_BOX
        crop_record = {"kind": "synthetic", "seed": SYNTHETIC_SEED,
                       "note": "drawn rectangle with noise; exercises the tool, not a cloth result"}
    else:
        provenance = json.loads(args.provenance.read_text())
        problems = fixture.crop_problems(provenance)
        if problems:
            sys.exit("refused:\n  " + "\n  ".join(problems))
        crop, box = Image.open(args.crop).convert("RGB"), tuple(args.box)
        crop_record = {"kind": "cloth", "file": args.crop.name, "sha256": sha256(args.crop),
                       "provenance": provenance}
    crop_record["size"] = list(crop.size)

    image, fitted = preprocess(numpy, Image, crop)
    try:
        coord_rows, label_row = fixture.box_prompt(box, crop.size, fitted, manifest["prompt"]["points"])
    except ValueError as error:
        sys.exit(f"refused: {error}")
    coords = numpy.array([coord_rows], dtype="float32")
    labels = numpy.array([label_row], dtype="float32")

    first, problems = run_pair(Interpreter, manifest, paths, image, coords, labels)
    second, _ = run_pair(Interpreter, manifest, paths, *preprocess(numpy, Image, crop)[:1], coords, labels)
    if not problems:
        masks, scores = flat(first["masks"]), flat(first["scores"])
        problems = fixture.output_problems(flat(first["image_embeddings"]), masks, scores)
    if not problems:
        embedding_cosine = fixture.cosine(flat(first["image_embeddings"]), flat(second["image_embeddings"]))
        mask_iou, score_error = fixture.mask_agreement(masks, flat(second["masks"]), scores, flat(second["scores"]))
        problems = fixture.repeat_problems(embedding_cosine, mask_iou, score_error)
    if problems:
        sys.exit("refused:\n  " + "\n  ".join(problems))

    args.out.mkdir(parents=True, exist_ok=True)
    tensors = {}
    for role, name in fixture.TENSOR_FILES.items():
        data = first[role].astype("<f4").tobytes()
        (args.out / name).write_bytes(data)
        tensors[role] = {
            "file": name, "sha256": hashlib.sha256(data).hexdigest(), "bytes": len(data),
            "shape": list(first[role].shape), "dtype": "float32", "byte_order": "little",
            "tensor_names": {model: entry["roles"][role]
                             for model, entry in manifest["files"].items() if role in entry["roles"]},
        }

    result = fixture.reference_manifest(
        models={role: {"file": entry["file"], "sha256": entry["sha256"]} for role, entry in manifest["files"].items()},
        crop=crop_record,
        preprocessing={
            "revision": fixture.PREPROCESS_REVISION, "colour": "RGB", "range": [0, 1], "layout": "NCHW",
            "interpolation": "area (Pillow BOX)", "fitted_size": list(fitted), "anchor": "top-left",
            "padding_rgb": list(fixture.PAD_RGB), "box_crop_pixels": list(box),
            "prompt_frame": manifest["prompt"]["frame"],
        },
        runtime={"runtime": "ai-edge-litert CPU interpreter", "version": ai_edge_litert.__version__,
                 "threads": 1, "delegates": "none requested", "numpy": numpy.__version__,
                 "pillow": PIL.__version__},
        tensors=tensors,
        results={
            "scores": scores, "foreground_fraction": fixture.foreground_fractions(masks),
            "repeat": {"embedding_cosine": embedding_cosine, "mask_iou": mask_iou, "score_abs_error": score_error,
                       "bytes_identical": all(first[r].tobytes() == second[r].tobytes() for r in first)},
        },
    )
    (args.out / "reference.json").write_text(json.dumps(result, indent=2) + "\n")
    kind = "reference candidate, not approved" if result["usable_as_reference"] else "synthetic, not a reference"
    print(f"wrote {args.out}/reference.json ({kind})")
    print(f"scores {scores}, foreground {result['results']['foreground_fraction']}")


if __name__ == "__main__":
    main()
