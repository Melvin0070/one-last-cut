"""Exports MobileSAM from its Apache-2.0 source to a LiteRT encoder and box-prompted decoder (decision 0006).

Writes candidate files and a manifest to a scratch directory outside the repository. Nothing it writes is
approved for the APK: pinning needs the sign-off in docs/plans/12-mobilesam-asset-intake.md.

The prompt embedding below follows the logic of segment-anything's prompt encoder (Apache-2.0, Meta Platforms),
which the MobileSAM source vendors unchanged.
"""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

from tools.models.abi import CANDIDATES, EMBEDDING, IMAGE_SIZE, bind, manifest, pairing_problems

SOURCE_REPOSITORY = "https://github.com/ChaoningZhang/MobileSAM"
SOURCE_COMMIT = "f706ad9c4eb7f219c00d9050e46328518ffb65d2"
WEIGHTS = "weights/mobile_sam.pt"
SEED = 20261225
# The converted graph may reorder float operations; a larger gap means the conversion changed the model.
PARITY_LIMIT = 1e-3
BOX_LIMIT = 1e-4


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for block in iter(lambda: stream.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def inside_a_repository(path):
    probe = path
    while not probe.exists():
        probe = probe.parent
    result = subprocess.run(["git", "-C", str(probe), "rev-parse", "--is-inside-work-tree"],
                            capture_output=True, text=True, check=False)
    return result.returncode == 0


def source_commit(source):
    return subprocess.run(["git", "-C", str(source), "rev-parse", "HEAD"],
                          capture_output=True, text=True, check=True).stdout.strip()


def build_modules(torch, sam):
    class Encoder(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.sam = sam

        def forward(self, image):
            return self.sam.image_encoder((image * 255.0 - self.sam.pixel_mean) / self.sam.pixel_std)

    class Decoder(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.sam = sam

        def forward(self, image_embeddings, point_coords, point_labels):
            prompt = self.sam.prompt_encoder
            labels = point_labels.unsqueeze(-1)
            sparse = prompt.pe_layer._pe_encoding((point_coords + 0.5) / IMAGE_SIZE)
            sparse = sparse * (labels != -1).to(sparse.dtype)
            sparse = sparse + prompt.not_a_point_embed.weight * (labels == -1).to(sparse.dtype)
            for index in range(prompt.num_point_embeddings):
                sparse = sparse + prompt.point_embeddings[index].weight * (labels == index).to(sparse.dtype)
            dense = prompt.no_mask_embed.weight.reshape(1, -1, 1, 1).expand(1, -1, EMBEDDING[2], EMBEDDING[3])
            masks, scores = self.sam.mask_decoder.predict_masks(
                image_embeddings=image_embeddings,
                image_pe=prompt.get_dense_pe(),
                sparse_prompt_embeddings=sparse,
                dense_prompt_embeddings=dense,
            )
            # `:ml` refuses a score outside [0, 1]; the raw IoU head is unbounded.
            return masks, scores.clamp(0.0, 1.0)

    return Encoder().eval(), Decoder().eval()


def box_gap(torch, sam, decoder, embedding, box):
    """Largest difference between our two-corner prompt and the source's own box path, on mask logits."""
    sparse, dense = sam.prompt_encoder(points=None, boxes=box.reshape(1, 4), masks=None)
    native, _ = sam.mask_decoder.predict_masks(
        image_embeddings=embedding, image_pe=sam.prompt_encoder.get_dense_pe(),
        sparse_prompt_embeddings=sparse, dense_prompt_embeddings=dense,
    )
    ours, _ = decoder(embedding, *prompt_tensors(torch, box, points=2))
    return (native - ours).abs().max().item()


def prompt_tensors(torch, box, points):
    coords = torch.zeros(1, points, 2)
    labels = torch.full((1, points), -1.0)
    coords[0, 0], coords[0, 1] = box[:2], box[2:]
    labels[0, 0], labels[0, 1] = 2.0, 3.0
    return coords, labels


def describe(details):
    return [{"name": d["name"], "dtype": d["dtype"].__name__, "shape": [int(v) for v in d["shape"]],
             "shape_signature": [int(v) for v in d["shape_signature"]]} for d in details]


def run_file(interpreter_class, path, inputs_by_shape):
    interpreter = interpreter_class(model_path=str(path))
    interpreter.allocate_tensors()
    for detail in interpreter.get_input_details():
        interpreter.set_tensor(detail["index"], inputs_by_shape[tuple(int(v) for v in detail["shape"])])
    interpreter.invoke()
    outputs = {tuple(int(v) for v in d["shape"]): interpreter.get_tensor(d["index"])
               for d in interpreter.get_output_details()}
    return describe(interpreter.get_input_details()), describe(interpreter.get_output_details()), outputs


def worst_gap(numpy, expected, actual_by_shape):
    return max(float(numpy.abs(e.detach().numpy() - actual_by_shape[tuple(e.shape)]).max()) for e in expected)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--source", type=Path, required=True, help=f"MobileSAM checkout at {SOURCE_COMMIT}")
    parser.add_argument("--out", type=Path, required=True, help="scratch directory outside any repository")
    parser.add_argument("--points", type=int, default=2,
                        help="prompt slots: the two box corners, then tap slots padded with label -1")
    args = parser.parse_args()

    if args.points < 2:
        sys.exit("refused: the box needs two prompt slots")
    if inside_a_repository(args.out.resolve()):
        sys.exit("refused: --out is inside a git repository; candidates stay in scratch until approved")
    found = source_commit(args.source)
    if found != SOURCE_COMMIT:
        sys.exit(f"refused: source is at {found}, expected {SOURCE_COMMIT}")
    weights = args.source / WEIGHTS
    if not weights.is_file():
        sys.exit(f"refused: {weights} not found")

    import ai_edge_litert
    from ai_edge_litert.interpreter import Interpreter
    import litert_torch
    import numpy
    import torch

    sys.path.insert(0, str(args.source))
    from mobile_sam import sam_model_registry

    torch.manual_seed(SEED)
    sam = sam_model_registry["vit_t"](checkpoint=str(weights)).eval()
    encoder, decoder = build_modules(torch, sam)

    image = torch.rand(1, 3, IMAGE_SIZE, IMAGE_SIZE)
    box = torch.tensor([200.0, 150.0, 820.0, 900.0])
    coords, labels = prompt_tensors(torch, box, args.points)
    with torch.no_grad():
        embedding = encoder(image)
        masks, scores = decoder(embedding, coords, labels)
        gap = box_gap(torch, sam, decoder, embedding, box)
    if gap > BOX_LIMIT:
        sys.exit(f"refused: two-corner prompt differs from the source box path by {gap}")
    if list(embedding.shape) != EMBEDDING or masks.shape[1] != CANDIDATES:
        sys.exit(f"refused: source produced embedding {list(embedding.shape)}, masks {list(masks.shape)}")

    args.out.mkdir(parents=True, exist_ok=True)
    paths = {"encoder": args.out / "mobilesam_encoder_fp32.tflite",
             "decoder": args.out / "mobilesam_decoder_fp32.tflite"}
    litert_torch.convert(encoder, (image,)).export(str(paths["encoder"]))
    litert_torch.convert(decoder, (embedding, coords, labels)).export(str(paths["decoder"]))

    enc_in, enc_out, enc_result = run_file(Interpreter, paths["encoder"], {tuple(image.shape): image.numpy()})
    dec_in, dec_out, dec_result = run_file(Interpreter, paths["decoder"], {
        tuple(embedding.shape): embedding.numpy(), tuple(coords.shape): coords.numpy(),
        tuple(labels.shape): labels.numpy()})

    files, problems = {}, pairing_problems(enc_out, dec_in)
    listings = {"encoder": (enc_in, enc_out, worst_gap(numpy, [embedding], enc_result)),
                "decoder": (dec_in, dec_out, worst_gap(numpy, [masks, scores], dec_result))}
    for role, (inputs, outputs, parity) in listings.items():
        roles, found_problems = bind(role, inputs, outputs, args.points)
        problems += [f"{role}: {p}" for p in found_problems]
        if parity > PARITY_LIMIT:
            problems.append(f"{role}: converted output differs from the source by {parity}")
        files[role] = {"file": paths[role].name, "sha256": sha256(paths[role]), "bytes": paths[role].stat().st_size,
                       "roles": roles, "inputs": inputs, "outputs": outputs, "max_abs_gap_vs_source": parity}
    if problems:
        sys.exit("refused:\n  " + "\n  ".join(problems))

    result = manifest({
        "source_repository": SOURCE_REPOSITORY, "source_commit": found, "source_licence": "Apache-2.0",
        "weights_file": WEIGHTS, "weights_sha256": sha256(weights), "torch_version": torch.__version__,
        "converter": "litert-torch", "converter_version": litert_torch.__version__,
        "runtime_check": "ai-edge-litert CPU interpreter", "runtime_check_version": ai_edge_litert.__version__,
    }, files, args.points)
    result["box_gap_vs_source"] = gap
    result["sample"] = {"seed": SEED, "note": "random image for tracing and parity; not a reference fixture"}
    (args.out / "manifest.json").write_text(json.dumps(result, indent=2) + "\n")
    print(f"wrote {args.out}/manifest.json; candidates only, not approved for the APK")


if __name__ == "__main__":
    main()
