"""The tensor layout a self-exported MobileSAM pair must have before `:ml` may bind it.

Mirrors `InferenceContract` in `:ml`: fixed float shapes, and raw mask logits laid out as
[...score dimensions, height, width]. Standard library only, so the check runs without the export toolchain.
"""

IMAGE_SIZE = 1024
EMBEDDING = [1, 256, 64, 64]
LOW_RES = 256
# SAM's decoder emits its single-mask token first, then the three multimask tokens.
CANDIDATES = 4
CANDIDATE_ORDER = ["single", "multimask_1", "multimask_2", "multimask_3"]

PROVENANCE_FIELDS = (
    "source_repository", "source_commit", "source_licence", "weights_file", "weights_sha256",
    "torch_version", "converter", "converter_version", "runtime_check", "runtime_check_version",
)


def expected(role, points):
    """Role name to shape, inputs then outputs."""
    if role == "encoder":
        return {"image": [1, 3, IMAGE_SIZE, IMAGE_SIZE]}, {"image_embeddings": EMBEDDING}
    if role == "decoder":
        return (
            {"image_embeddings": EMBEDDING, "point_coords": [1, points, 2], "point_labels": [1, points]},
            {"masks": [1, CANDIDATES, LOW_RES, LOW_RES], "scores": [1, CANDIDATES]},
        )
    raise ValueError(f"unknown role {role}")


def _bind_side(side, wanted, tensors, roles, problems):
    names = [t["name"] for t in tensors]
    if len(set(names)) != len(names):
        problems.append(f"{side}: duplicate tensor names {names}")
        return
    if len(tensors) != len(wanted):
        problems.append(f"{side}: expected {len(wanted)} tensors, file has {len(tensors)}")
        return
    for t in tensors:
        if t["dtype"] != "float32":
            problems.append(f"{side} {t['name']}: type {t['dtype']}, expected float32")
        if list(t["shape_signature"]) != list(t["shape"]):
            problems.append(f"{side} {t['name']}: dynamic shape {t['shape_signature']}")
    # Converter-chosen names carry no meaning, so a role is identified by its shape, which must be unique.
    for role, shape in wanted.items():
        matches = [t["name"] for t in tensors if list(t["shape"]) == shape]
        if len(matches) == 1:
            roles[role] = matches[0]
        else:
            problems.append(f"{side} {role}: {len(matches)} tensors of shape {shape}")


def bind(role, inputs, outputs, points):
    """Returns (role name to the file's tensor name, problems). Any problem refuses the file."""
    wanted_in, wanted_out = expected(role, points)
    roles, problems = {}, []
    _bind_side("input", wanted_in, inputs, roles, problems)
    _bind_side("output", wanted_out, outputs, roles, problems)
    return roles, problems


def pairing_problems(encoder_outputs, decoder_inputs):
    produced = [list(t["shape"]) for t in encoder_outputs]
    if any(list(t["shape"]) in produced for t in decoder_inputs):
        return []
    return [f"no decoder input accepts the encoder output {produced}"]


def manifest(provenance, files, points):
    missing = [field for field in PROVENANCE_FIELDS if not provenance.get(field)]
    if missing:
        raise ValueError(f"provenance missing: {missing}")
    return {
        "version": 1,
        # Hashes below identify these bytes only. Pinning into the APK needs sign-off (plan 12).
        "approval": "none",
        "provenance": dict(provenance),
        "prompt": {
            "points": points,
            "frame": f"encoder input pixels, {IMAGE_SIZE} x {IMAGE_SIZE}, x then y",
            "labels": {"padding": -1, "negative": 0, "positive": 1, "box_top_left": 2, "box_bottom_right": 3},
        },
        "image": {"colour": "RGB", "range": [0, 1], "layout": "NCHW", "normalisation": "in graph"},
        "masks": {"values": "raw logits", "candidate_order": CANDIDATE_ORDER},
        "scores": {"values": "predicted IoU clamped to [0, 1] in graph"},
        "files": files,
    }
