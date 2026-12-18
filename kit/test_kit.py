"""Verify the distributed PDF with macOS PDFKit/CoreGraphics and OpenCV."""

import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import cv2
import numpy as np

KIT = Path(__file__).resolve().parent


class MarkerKitTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.directory = Path(tmp.name)
        cls.pdf = cls.directory / 'kit.pdf'
        subprocess.run([sys.executable, str(KIT / 'generate.py'), str(cls.pdf)], check=True)
        cls.pages = json.loads(subprocess.check_output([
            'swift', str(KIT / 'render_for_test.swift'), str(cls.pdf), tmp.name,
        ]))

    def image(self, i):
        image = cv2.imread(str(self.directory / f'page-{i + 2}.pgm'), cv2.IMREAD_GRAYSCALE)
        self.assertIsNotNone(image)
        self.assertEqual(image.shape, (2970, 2100))
        return image

    def test_committed_pdf_matches_and_generation_is_deterministic(self):
        copy = self.directory / 'copy.pdf'
        subprocess.run([sys.executable, str(KIT / 'generate.py'), str(copy)], check=True)
        self.assertEqual(self.pdf.read_bytes(), copy.read_bytes())
        self.assertEqual(self.pdf.read_bytes(), (KIT / 'marker-kit.pdf').read_bytes())

    def test_a4_portrait_and_print_instructions(self):
        self.assertEqual(len(self.pages), 7)
        for page in self.pages:
            self.assertAlmostEqual(page['width'] * 25.4 / 72, 210, delta=0.01)
            self.assertAlmostEqual(page['height'] * 25.4 / 72, 297, delta=0.01)
            self.assertEqual(page['rotation'], 0)
        for i, page in enumerate(self.pages[1:]):
            self.assertRegex(page['text'], rf'\bT{i}\b')
            self.assertIn('Print at 100 %. This bar must measure 100 mm.', page['text'])

    def test_sampled_full_pages_decode_all_ids(self):
        dictionary = cv2.aruco.getPredefinedDictionary(cv2.aruco.DICT_APRILTAG_36h11)
        expected = np.array([[45, 88.5], [165, 88.5], [165, 208.5], [45, 208.5]])
        for i in range(6):
            image = self.image(i)
            # Cover the native raster and multiple finite-pixel samplings. An
            # uninterrupted crosshair fails at some, but not all, resolutions.
            for divisor in (1, 2, 3, 4, 5, 10, 20):
                size = (2100 // divisor, 2970 // divisor)
                sampled = (image if divisor == 1 else
                           cv2.resize(image, size, interpolation=cv2.INTER_AREA))
                for mode in (cv2.aruco.CORNER_REFINE_APRILTAG, cv2.aruco.CORNER_REFINE_SUBPIX):
                    with self.subTest(tag=i, width=size[0], refinement=mode):
                        params = cv2.aruco.DetectorParameters()
                        params.cornerRefinementMethod = mode
                        detector = cv2.aruco.ArucoDetector(dictionary, params)
                        corners, ids, _ = detector.detectMarkers(sampled)
                        self.assertIsNotNone(ids)
                        self.assertEqual(ids.flatten().tolist(), [i])
                        np.testing.assert_allclose(
                            corners[0][0] * [210 / size[0], 297 / size[1]],
                            expected, atol=max(0.3, 0.1 * divisor),
                        )

    def test_120mm_centred_outer_border(self):
        for i in range(6):
            with self.subTest(tag=i):
                image = self.image(i)
                # Check each border through its middle, excluding the crosshair.
                for y in (960, 2010):
                    self.assertTrue(np.all(image[y, 451:1048] < 5))
                    self.assertTrue(np.all(image[y, 1052:1649] < 5))
                for x in (525, 1575):
                    self.assertTrue(np.all(image[886:1483, x] < 5))
                    self.assertTrue(np.all(image[1487:2084, x] < 5))

    def test_quiet_zone_and_crosshair(self):
        for i in range(6):
            with self.subTest(tag=i):
                image = self.image(i)
                quiet = np.ones(image.shape, dtype=bool)
                quiet[:685] = quiet[2285:] = False
                quiet[:, :250] = quiet[:, 1850:] = False
                quiet[885:2085, 450:1650] = False
                quiet[1483:1487] = quiet[:, 1048:1052] = False
                self.assertTrue(np.all(image[quiet] > 250))
                for axis, start, end in ((image[:, 1049], 885, 2085),
                                         (image[1484, :], 450, 1650)):
                    self.assertTrue(np.all(axis[:start-10] < 5))
                    self.assertTrue(np.all(axis[end+10:] < 5))
                    self.assertTrue(np.all(axis[start-10:start] > 250))
                    self.assertTrue(np.all(axis[end:end+10] > 250))
                    self.assertTrue(np.all(axis[start:start+10] < 5))
                    self.assertTrue(np.all(axis[end-10:end] < 5))
                    self.assertTrue(np.all((100 < axis[start+10:end-10]) &
                                           (axis[start+10:end-10] < 180)))
                for line in (image[960, :], image[:, 460]):
                    centre = len(line) // 2
                    self.assertTrue(np.all((100 < line[centre-1:centre+1]) &
                                           (line[centre-1:centre+1] < 180)))
                    self.assertTrue(np.all(line[[centre-4, centre+3]] < 5))
                for line in (image[700, :], image[:, 300]):
                    centre = len(line) // 2
                    self.assertTrue(np.all(line[centre-1:centre+1] < 5))
                    self.assertTrue(np.all(line[[centre-4, centre+3]] > 250))

    def test_check_bar_has_101_ticks_at_one_mm_intervals(self):
        for i in range(6):
            with self.subTest(tag=i):
                image = self.image(i)
                # Read above the bar baseline, between the short tick tips and the baseline.
                row = image[2550, 400:1600] < 128
                starts = np.flatnonzero(row & ~np.r_[False, row[:-1]]) + 400
                self.assertEqual(len(starts), 101)
                np.testing.assert_allclose(np.diff(starts), 10, atol=1)
                self.assertEqual(starts[-1] - starts[0], 1000)
                self.assertTrue(np.all(image[2579, starts[0]+1:starts[-1]] < 128))

    def test_guide_names_all_readings_and_layout(self):
        text = self.pages[0]['text']
        self.assertIn('GUIDE', text)
        self.assertRegex(text, r'T3\s+T4\s+T5')
        self.assertRegex(text, r'T0\s+T1\s+T2')
        self.assertIn('Far long edge', text)
        self.assertIn('Near long edge', text)
        pairs = ['01', '14', '43', '30', '04', '13', '12', '25', '54', '15', '24',
                 '02', '35', '05', '23']
        for i, (a, b) in enumerate(pairs, start=1):
            self.assertRegex(text, rf'\bd{i}\s+T{a}\s+to\s+T{b}\b')
        self.assertIn('Optional', text)
        self.assertIn('30 to 50 mm', text)
        self.assertIn('0.5 mm', text)


if __name__ == '__main__':
    unittest.main()
