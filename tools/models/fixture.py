"""The rules a reference fixture must meet before `:ml` may use it for the backend self-test.

Mirrors `InferenceContract` and `SelfTestEligibility` in `:ml` and plan 12 steps 3 and 4. Standard library only,
so the rules are tested without the model runtime.
"""
import math

from tools.models.abi import CANDIDATES, IMAGE_SIZE

# Cloth-reading spec 8.3, as `assessSelfTest` applies them. A laptop repeat that misses these could never
# serve as the reference a phone backend is held to.
COSINE_LIMIT = 0.995
MASK_IOU_LIMIT = 0.98
SCORE_ERROR_LIMIT = 0.02

# Bump when `fit`, the padding or the prompt mapping changes; a fixture names the revision that made it.
PREPROCESS_REVISION = 1
# The source pads after normalising, which is the mean colour in [0, 1] input terms. Black padding would
# put an edge the model never saw in training along the bottom and right.
PAD_RGB = (123.675 / 255.0, 116.28 / 255.0, 103.53 / 255.0)

CROP_FIELDS = (
    "cleared_by", "permission", "captured_on", "calibration_revision", "rectification_revision", "table_to_crop",
)

TENSOR_FILES = {
    "image": "ref_input.bin",
    "image_embeddings": "ref_embed.bin",
    "point_coords": "ref_point_coords.bin",
    "point_labels": "ref_point_labels.bin",
    "masks": "ref_mask.bin",
    "scores": "ref_scores.bin",
}


def fit(width, height):
    """Size of the crop inside the square model input, aspect kept, anchored top-left."""
    if width <= 0 or height <= 0:
        raise ValueError(f"crop is {width} x {height}")
    scale = IMAGE_SIZE / max(width, height)
    return max(1, round(width * scale)), max(1, round(height * scale))


def box_prompt(box, crop_size, fitted_size, points):
    """Box in crop pixels to (point_coords, point_labels) in model input pixels."""
    if points < 2:
        raise ValueError("the box needs two prompt slots")
    x0, y0, x1, y1 = box
    width, height = crop_size
    if not (0 <= x0 < x1 <= width and 0 <= y0 < y1 <= height):
        raise ValueError(f"box {list(box)} is not inside the {width} x {height} crop, top-left then bottom-right")
    sx, sy = fitted_size[0] / width, fitted_size[1] / height
    coords = [[x0 * sx, y0 * sy], [x1 * sx, y1 * sy]] + [[0.0, 0.0]] * (points - 2)
    labels = [2.0, 3.0] + [-1.0] * (points - 2)
    return coords, labels


def crop_problems(provenance):
    return [f"crop provenance missing: {field}" for field in CROP_FIELDS if not provenance.get(field)]


def cosine(expected, actual):
    dot = norm_a = norm_b = 0.0
    for a, b in zip(expected, actual, strict=True):
        dot += a * b
        norm_a += a * a
        norm_b += b * b
    if norm_a == 0.0 or norm_b == 0.0:
        return None
    return max(-1.0, min(1.0, dot / math.sqrt(norm_a * norm_b)))


def mask_agreement(expected_masks, actual_masks, expected_scores, actual_scores):
    """(worst mask IoU at logit >= 0, worst score error) over candidates, as `decoderMatch` computes them."""
    per_mask = len(expected_masks) // len(expected_scores)
    worst_iou, worst_error = 1.0, 0.0
    for index, (a, b) in enumerate(zip(expected_scores, actual_scores, strict=True)):
        worst_error = max(worst_error, abs(a - b))
        intersection = union = 0
        for offset in range(index * per_mask, (index + 1) * per_mask):
            x, y = expected_masks[offset] >= 0.0, actual_masks[offset] >= 0.0
            union += x or y
            intersection += x and y
        if union:
            worst_iou = min(worst_iou, intersection / union)
    return worst_iou, worst_error


def foreground_fractions(masks):
    per_mask = len(masks) // CANDIDATES
    return [sum(1 for v in masks[i * per_mask:(i + 1) * per_mask] if v >= 0.0) / per_mask for i in range(CANDIDATES)]


def output_problems(embedding, masks, scores):
    problems = []
    for name, values in (("embedding", embedding), ("masks", masks), ("scores", scores)):
        if not all(math.isfinite(v) for v in values):
            problems.append(f"{name}: not finite")
    if not problems:
        if not any(v != 0.0 for v in embedding):
            problems.append("embedding: all zero")
        if not any(v >= 0.0 for v in masks):
            problems.append("masks: no foreground pixel in any candidate")
        if not all(0.0 <= v <= 1.0 for v in scores):
            problems.append(f"scores: outside [0, 1]: {list(scores)}")
    return problems


def repeat_problems(embedding_cosine, mask_iou, score_error):
    problems = []
    if embedding_cosine is None or embedding_cosine < COSINE_LIMIT:
        problems.append(f"repeat: embedding cosine {embedding_cosine}, needs {COSINE_LIMIT}")
    if mask_iou < MASK_IOU_LIMIT:
        problems.append(f"repeat: mask IoU {mask_iou}, needs {MASK_IOU_LIMIT}")
    if score_error > SCORE_ERROR_LIMIT:
        problems.append(f"repeat: score error {score_error}, allowed {SCORE_ERROR_LIMIT}")
    return problems


def reference_manifest(models, crop, preprocessing, runtime, tensors, results):
    if crop.get("kind") not in ("cloth", "synthetic"):
        raise ValueError(f"unknown crop kind {crop.get('kind')}")
    if crop["kind"] == "cloth":
        problems = crop_problems(crop.get("provenance", {}))
        if problems or not crop.get("sha256"):
            raise ValueError(f"cloth crop is not traceable: {problems or 'no crop hash'}")
    missing = sorted(set(TENSOR_FILES) - set(tensors))
    if missing:
        raise ValueError(f"tensors missing: {missing}")
    return {
        "version": 1,
        # A fixture is staged with its model pair only after the sign-off in plan 12.
        "approval": "none",
        # A drawn pattern exercises the tool; spec 8.3 needs a real cloth crop.
        "usable_as_reference": crop["kind"] == "cloth",
        "models": models,
        "crop": crop,
        "preprocessing": preprocessing,
        "runtime": runtime,
        "tensors": tensors,
        "results": results,
    }
