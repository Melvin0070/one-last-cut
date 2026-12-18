import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

import cv2
import numpy as np


class SceneTest(unittest.TestCase):
    def render(self, *options):
        with TemporaryDirectory() as temp:
            path = Path(temp) / "scene"
            subprocess.run(
                [sys.executable, str(Path(__file__).with_name("generate.py")), str(path), *options],
                check=True,
                capture_output=True,
            )
            png = (path / "scene.png").read_bytes()
            raw_truth = (path / "truth.json").read_bytes()
        image = cv2.imdecode(np.frombuffer(png, np.uint8), cv2.IMREAD_COLOR)
        self.assertIsNotNone(image)
        truth = json.loads(raw_truth)
        self.assertEqual(image.shape, (truth["image"]["height_px"], truth["image"]["width_px"], 3))
        self.assertTrue(truth["synthetic"])
        return png, raw_truth, image, truth

    @staticmethod
    def project(points, truth):
        xy = np.atleast_2d(points)
        homogeneous = np.column_stack((xy, np.ones(len(xy))))
        projected = homogeneous @ np.asarray(truth["table_mm_to_image_px"]).T
        return projected[:, :2] / projected[:, 2:]

    def pixel(self, image, truth, xy):
        x, y = np.rint(self.project(xy, truth)[0]).astype(int)
        return image[y, x].astype(int)

    def test_clean_scene_geometry_and_pixels(self):
        _, _, image, truth = self.render("--blur", "0", "--glare", "0")
        table = truth["table"]["outer_mm"]
        self.assertEqual(len(table), 4)
        table_image = self.project(table, truth)
        self.assertTrue(np.all(table_image > 0))
        self.assertTrue(np.all(table_image < [image.shape[1], image.shape[0]]))
        self.assertFalse(np.allclose(truth["table_mm_to_image_px"][2][:2], 0))
        tags = truth["tags"]
        self.assertEqual(truth["tag_family"], "36h11")
        self.assertEqual([tag["id"] for tag in tags], list(range(6)))
        self.assertEqual(tags[0]["center_mm"], [0, 0])
        for row in (tags[:3], tags[3:]):
            centers = np.array([tag["center_mm"] for tag in row])
            self.assertTrue(np.all(np.diff(centers[:, 0]) > 0))
            np.testing.assert_allclose(centers[1], (centers[0] + centers[2]) / 2)
            self.assertTrue(np.all(centers[:, 1] == centers[0, 1]))
        self.assertGreater(tags[3]["center_mm"][1], 0)
        dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
        corners, ids, _ = cv2.aruco.ArucoDetector(dictionary).detectMarkers(image)
        self.assertIsNotNone(ids)
        self.assertCountEqual(ids.ravel(), range(6))
        detected = dict(zip(ids.ravel(), corners))
        for tag in tags:
            with self.subTest(tag=tag["id"]):
                xy = np.array(tag["corners_mm"])
                np.testing.assert_allclose(np.linalg.norm(xy - np.roll(xy, 1, axis=0), axis=1), 120)
                np.testing.assert_allclose(xy.mean(axis=0), tag["center_mm"])
                np.testing.assert_allclose(detected[tag["id"]][0], self.project(xy, truth), atol=2)

        cloth = truth["cloth"]
        self.assertGreater(len(cloth["outer_mm"]), 4)
        self.assertGreaterEqual(len(cloth["holes_mm"]), 1)
        self.assertGreaterEqual(len(cloth["borders_mm"]), 1)
        wood = self.pixel(image, truth, (-120, 520))
        for hole in cloth["holes_mm"]:
            np.testing.assert_array_equal(self.pixel(image, truth, np.mean(hole, axis=0)), wood)
        border = self.pixel(image, truth, np.mean(cloth["borders_mm"][0], axis=0))
        interior = [self.pixel(image, truth, (x, 580)) for x in range(260, 380, 5)]
        self.assertGreater(len({tuple(pixel) for pixel in interior}), 8)
        for material in (wood, *interior):
            self.assertGreater(np.linalg.norm(border - material), 50)
        for material in interior:
            self.assertGreater(np.linalg.norm(wood - material), 50)

    def test_effects_are_deterministic_and_change_pixels_not_geometry(self):
        png, raw_truth, image, truth = self.render()
        png_again, truth_again, _, _ = self.render()
        self.assertEqual(png_again, png)
        self.assertEqual(truth_again, raw_truth)
        other_seed = self.render("--seed", "5")
        self.assertNotEqual(other_seed[0], png)
        _, _, clean, clean_truth = self.render("--blur", "0", "--glare", "0")
        _, _, blurred, _ = self.render("--glare", "0")
        for key in ("table", "tags", "cloth", "table_mm_to_image_px"):
            self.assertEqual(truth[key], clean_truth[key])
        self.assertGreater(truth["effects"]["blur_sigma_px"], 0)
        glare = truth["effects"]["glare"]
        x, y = map(round, glare["center_px"])
        self.assertGreater(image[y, x].astype(int).sum(), blurred[y, x].astype(int).sum() + 25)
        self.assertLess(
            cv2.Laplacian(blurred, cv2.CV_64F).var(),
            cv2.Laplacian(clean, cv2.CV_64F).var(),
        )


if __name__ == "__main__":
    unittest.main()
