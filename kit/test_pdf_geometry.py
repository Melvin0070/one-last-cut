"""Check the committed vector PDF geometry without platform libraries."""

from pathlib import Path
import re
import unittest

PDF = Path(__file__).with_name('marker-kit.pdf')
NUMBER = r'-?\d+(?:\.\d+)?'


class PdfGeometryTest(unittest.TestCase):
    def test_seven_a4_portrait_pages(self):
        document = PDF.read_text(encoding='ascii')
        boxes = re.findall(r'/MediaBox \[0 0 (' + NUMBER + r') (' + NUMBER + r')\]', document)
        self.assertEqual(len(boxes), 7)
        self.assertIn('/Count 7', document)
        for width, height in boxes:
            self.assertAlmostEqual(float(width), 210 * 72 / 25.4, delta=0.000001)
            self.assertAlmostEqual(float(height), 297 * 72 / 25.4, delta=0.000001)

    def test_all_six_check_bars_are_100_mm_in_pdf_points(self):
        document = PDF.read_text(encoding='ascii')
        streams = re.findall(r'\nstream\n(.*?)endstream', document, re.DOTALL)
        self.assertEqual(len(streams), 7)
        for tag_id, stream in enumerate(streams[1:]):
            with self.subTest(tag=tag_id):
                # This generator uses one uniform mm-to-point transform per vector page.
                transforms = re.findall(
                    r'^(' + NUMBER + r') 0 0 (' + NUMBER + r') 0 0 cm$',
                    stream, re.MULTILINE,
                )
                self.assertEqual(stream.count(' cm'), 1)
                self.assertEqual(len(transforms), 1)
                scale_x, scale_y = map(float, transforms[0])
                self.assertEqual(scale_x, scale_y)
                bars = re.findall(
                    r'^0 G 0\.3 w (' + NUMBER + r') 39 m (' + NUMBER + r') 39 l S$',
                    stream, re.MULTILINE,
                )
                self.assertEqual(len(bars), 1)
                start, end = map(float, bars[0])
                self.assertAlmostEqual((end - start) * scale_x, 100 * 72 / 25.4,
                                       delta=0.000001)


if __name__ == '__main__':
    unittest.main()
