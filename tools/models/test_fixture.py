import unittest

from tools.models import fixture
from tools.models.abi import CANDIDATES

PROVENANCE = {field: "x" for field in fixture.CROP_FIELDS}
TENSORS = {role: {"file": name} for role, name in fixture.TENSOR_FILES.items()}


def manifest(crop):
    return fixture.reference_manifest({}, crop, {}, {}, TENSORS, {})


class FitTest(unittest.TestCase):
    def test_long_side_fills_the_input_and_aspect_is_kept(self):
        self.assertEqual(fixture.fit(2048, 1024), (1024, 512))
        self.assertEqual(fixture.fit(500, 1000), (512, 1024))

    def test_empty_crop_is_refused(self):
        with self.assertRaises(ValueError):
            fixture.fit(0, 10)


class BoxPromptTest(unittest.TestCase):
    def test_corners_scale_into_the_model_frame_with_box_labels(self):
        coords, labels = fixture.box_prompt((100, 200, 1900, 900), (2048, 1024), (1024, 512), points=2)
        self.assertEqual(coords, [[50.0, 100.0], [950.0, 450.0]])
        self.assertEqual(labels, [2.0, 3.0])

    def test_spare_slots_are_padding(self):
        coords, labels = fixture.box_prompt((0, 0, 10, 10), (10, 10), (1024, 1024), points=4)
        self.assertEqual(coords[2:], [[0.0, 0.0], [0.0, 0.0]])
        self.assertEqual(labels, [2.0, 3.0, -1.0, -1.0])

    def test_box_outside_the_crop_or_reversed_is_refused(self):
        for box in ((0, 0, 11, 10), (5, 0, 5, 10), (8, 0, 2, 10), (-1, 0, 5, 5)):
            with self.subTest(box=box), self.assertRaises(ValueError):
                fixture.box_prompt(box, (10, 10), (1024, 1024), points=2)

    def test_one_slot_cannot_hold_a_box(self):
        with self.assertRaises(ValueError):
            fixture.box_prompt((0, 0, 5, 5), (10, 10), (1024, 1024), points=1)


class AgreementTest(unittest.TestCase):
    def test_cosine_of_identical_and_opposite_vectors(self):
        self.assertAlmostEqual(fixture.cosine([1.0, 2.0], [1.0, 2.0]), 1.0)
        self.assertAlmostEqual(fixture.cosine([1.0, 2.0], [-1.0, -2.0]), -1.0)

    def test_cosine_of_a_zero_vector_is_undefined(self):
        self.assertIsNone(fixture.cosine([0.0, 0.0], [1.0, 2.0]))

    def test_worst_candidate_decides_iou_and_score_error(self):
        expected = [1.0, 1.0, -1.0, -1.0] + [1.0, 1.0, 1.0, -1.0]
        actual = [1.0, 1.0, -1.0, -1.0] + [1.0, -1.0, -1.0, -1.0]
        iou, error = fixture.mask_agreement(expected, actual, [0.9, 0.8], [0.9, 0.75])
        self.assertAlmostEqual(iou, 1 / 3)
        self.assertAlmostEqual(error, 0.05)

    def test_zero_logit_counts_as_foreground(self):
        iou, _ = fixture.mask_agreement([0.0, -1.0], [1.0, -1.0], [0.5], [0.5])
        self.assertEqual(iou, 1.0)

    def test_repeat_must_meet_the_self_test_limits(self):
        self.assertEqual(fixture.repeat_problems(1.0, 1.0, 0.0), [])
        self.assertEqual(len(fixture.repeat_problems(0.99, 0.97, 0.03)), 3)
        self.assertEqual(len(fixture.repeat_problems(None, 1.0, 0.0)), 1)


class OutputTest(unittest.TestCase):
    def test_sound_outputs_pass(self):
        self.assertEqual(fixture.output_problems([0.1], [-1.0, 2.0], [0.0, 1.0]), [])

    def test_each_fault_is_named(self):
        cases = {
            "embedding: not finite": ([float("nan")], [1.0], [0.5]),
            "embedding: all zero": ([0.0], [1.0], [0.5]),
            "masks: no foreground": ([0.1], [-1.0], [0.5]),
            "scores: outside": ([0.1], [1.0], [1.5]),
        }
        for wanted, (embedding, masks, scores) in cases.items():
            with self.subTest(wanted=wanted):
                problems = fixture.output_problems(embedding, masks, scores)
                self.assertTrue(any(p.startswith(wanted) for p in problems), problems)

    def test_foreground_fraction_is_per_candidate(self):
        masks = [1.0, -1.0] * CANDIDATES
        self.assertEqual(fixture.foreground_fractions(masks), [0.5] * CANDIDATES)


class ManifestTest(unittest.TestCase):
    def test_cloth_crop_needs_every_provenance_field_and_a_hash(self):
        for field in fixture.CROP_FIELDS:
            partial = {k: v for k, v in PROVENANCE.items() if k != field}
            with self.subTest(field=field), self.assertRaises(ValueError):
                manifest({"kind": "cloth", "sha256": "ab", "provenance": partial})
        with self.assertRaises(ValueError):
            manifest({"kind": "cloth", "provenance": PROVENANCE})

    def test_cloth_fixture_is_usable_but_never_approved(self):
        result = manifest({"kind": "cloth", "sha256": "ab", "provenance": PROVENANCE})
        self.assertTrue(result["usable_as_reference"])
        self.assertEqual(result["approval"], "none")

    def test_synthetic_fixture_is_not_a_reference(self):
        self.assertFalse(manifest({"kind": "synthetic"})["usable_as_reference"])

    def test_unknown_kind_and_missing_tensor_are_refused(self):
        with self.assertRaises(ValueError):
            manifest({"kind": "photo"})
        with self.assertRaises(ValueError):
            fixture.reference_manifest({}, {"kind": "synthetic"}, {}, {}, {"image": {}}, {})


if __name__ == "__main__":
    unittest.main()
