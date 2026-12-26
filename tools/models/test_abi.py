"""T-503 export contract. Synthetic tensor listings only; no model file is read here."""
import unittest

from tools.models.abi import PROVENANCE_FIELDS, bind, manifest, pairing_problems


def tensor(name, shape, dtype="float32", signature=None):
    return {"name": name, "dtype": dtype, "shape": shape,
            "shape_signature": shape if signature is None else signature}


ENCODER_IN = [tensor("args_0", [1, 3, 1024, 1024])]
ENCODER_OUT = [tensor("out_0", [1, 256, 64, 64])]
DECODER_IN = [tensor("a", [1, 256, 64, 64]), tensor("b", [1, 2, 2]), tensor("c", [1, 2])]
DECODER_OUT = [tensor("m", [1, 4, 256, 256]), tensor("s", [1, 4])]


def provenance():
    return {field: "x" for field in PROVENANCE_FIELDS}


class BindTest(unittest.TestCase):
    def test_encoder_roles_are_bound_to_the_file_names(self):
        roles, problems = bind("encoder", ENCODER_IN, ENCODER_OUT, points=2)
        self.assertEqual(problems, [])
        self.assertEqual(roles, {"image": "args_0", "image_embeddings": "out_0"})

    def test_decoder_takes_both_box_corners_in_one_call(self):
        roles, problems = bind("decoder", DECODER_IN, DECODER_OUT, points=2)
        self.assertEqual(problems, [])
        self.assertEqual(roles["point_coords"], "b")
        self.assertEqual(roles["point_labels"], "c")
        self.assertEqual(roles["masks"], "m")
        self.assertEqual(roles["scores"], "s")

    def test_single_point_decoder_is_refused(self):
        one_point = [DECODER_IN[0], tensor("b", [1, 1, 2]), tensor("c", [1, 1])]
        _, problems = bind("decoder", one_point, DECODER_OUT, points=2)
        self.assertTrue(problems)

    def test_channel_last_mask_is_refused(self):
        _, problems = bind("decoder", DECODER_IN, [tensor("m", [1, 256, 256, 1]), tensor("s", [1, 1])], points=2)
        self.assertTrue(problems)

    def test_dynamic_shape_is_refused(self):
        dynamic = [tensor("args_0", [1, 3, 1024, 1024], signature=[-1, 3, 1024, 1024])]
        _, problems = bind("encoder", dynamic, ENCODER_OUT, points=2)
        self.assertTrue(problems)

    def test_wrong_type_is_refused(self):
        _, problems = bind("encoder", [tensor("args_0", [1, 3, 1024, 1024], dtype="uint8")], ENCODER_OUT, points=2)
        self.assertTrue(problems)

    def test_extra_tensor_is_refused(self):
        _, problems = bind("encoder", ENCODER_IN + [tensor("extra", [1])], ENCODER_OUT, points=2)
        self.assertTrue(problems)

    def test_duplicate_names_are_refused(self):
        same = [tensor("m", [1, 4, 256, 256]), tensor("m", [1, 4])]
        _, problems = bind("decoder", DECODER_IN, same, points=2)
        self.assertTrue(problems)

    def test_tap_slots_change_the_prompt_shape(self):
        taps = [DECODER_IN[0], tensor("b", [1, 6, 2]), tensor("c", [1, 6])]
        _, problems = bind("decoder", taps, DECODER_OUT, points=6)
        self.assertEqual(problems, [])


class PairingTest(unittest.TestCase):
    def test_encoder_output_feeds_the_decoder(self):
        self.assertEqual(pairing_problems(ENCODER_OUT, DECODER_IN), [])

    def test_mismatched_embedding_is_refused(self):
        self.assertTrue(pairing_problems([tensor("out_0", [1, 64, 64, 256])], DECODER_IN))


class ManifestTest(unittest.TestCase):
    def test_missing_provenance_is_refused(self):
        incomplete = provenance()
        incomplete["weights_sha256"] = ""
        with self.assertRaises(ValueError):
            manifest(incomplete, files={}, points=2)

    def test_manifest_is_marked_unapproved(self):
        result = manifest(provenance(), files={}, points=2)
        self.assertEqual(result["approval"], "none")
        self.assertEqual(result["prompt"]["points"], 2)


if __name__ == "__main__":
    unittest.main()
