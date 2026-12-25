from fractions import Fraction
import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import generate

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
        # A view from above the right-handed table must reverse orientation in y-down pixels.
        right, far = table_image[1] - table_image[0], table_image[3] - table_image[0]
        self.assertLess(right[0] * far[1] - right[1] * far[0], 0)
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

    def test_tag_texel_edges_match_truth_before_photo_resampling(self):
        with patch.object(cv2, "warpPerspective", side_effect=lambda scene, *_args, **_kw: scene) as warp:
            plane, truth = generate.render(0, 0, 0)
        raster_to_image = warp.call_args.args[1]
        raster_to_table = np.linalg.solve(truth["table_mm_to_image_px"], raster_to_image)
        black = (plane == 0).all(axis=2).astype(np.uint8)
        _, _, stats, _ = cv2.connectedComponentsWithStats(black)
        # The outer black cells form a connected frame enclosing the entire tag.
        frames = [row[:4] for row in stats[1:] if row[2] == row[3] == 120]
        self.assertEqual(len(frames), 6)
        expected = {tuple(np.asarray(tag["corners_mm"]).min(axis=0)) for tag in truth["tags"]}
        for x, y, width, height in frames:
            for dx, dy in ((-0.5, -0.5), (width - 0.5, height - 0.5)):
                mm = raster_to_table @ [x + dx, y + dy, 1]
                np.testing.assert_allclose(mm, [*np.rint(mm[:2]), 1], atol=1e-9)
            lower = raster_to_table @ [x - 0.5, y - 0.5, 1]
            expected.remove(tuple(np.rint(lower[:2])))
        self.assertFalse(expected)

    def test_homography_is_the_exact_solution_rounded_once(self):
        exact = generate.homography(generate.TABLE, generate.TABLE_IMAGE)
        self.assertEqual(exact[2][2], 1)
        for (x, y), (u, v) in zip(generate.TABLE, generate.TABLE_IMAGE):
            px, py, w = (row[0] * x + row[1] * y + row[2] for row in exact)
            self.assertEqual((px / w, py / w), (u, v))
        self.assertTrue(all(isinstance(value, Fraction) for row in exact for value in row))
        # No platform's linear algebra touches the stored matrix, so its JSON bytes are the same everywhere.
        _, truth = generate.render(0, 0, 0)
        self.assertEqual(truth["table_mm_to_image_px"], [[float(value) for value in row] for row in exact])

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

    def test_classic_layout_moves_only_the_cloth_clear_of_the_sheets(self):
        _, _, _, capture = self.render("--blur", "0", "--glare", "0")
        _, _, image, truth = self.render("--blur", "0", "--glare", "0", "--layout", "classic")
        self.assertEqual(truth["layout"], "classic")
        for key in ("table", "tags", "table_mm_to_image_px"):
            self.assertEqual(truth[key], capture[key])
        outer = np.array(truth["cloth"]["outer_mm"])
        lo, hi = outer.min(axis=0) - 30, outer.max(axis=0) + 30
        for tag in truth["tags"]:
            sheet = np.array(tag["sheet_mm"])
            apart = (sheet.max(axis=0) < lo) | (sheet.min(axis=0) > hi)
            self.assertTrue(apart.any(), f"sheet {tag['id']} enters the classic ring")
        wood = self.pixel(image, truth, (-120, 520))
        for hole in truth["cloth"]["holes_mm"]:
            np.testing.assert_array_equal(self.pixel(image, truth, np.mean(hole, axis=0)), wood)


if __name__ == "__main__":
    unittest.main()
