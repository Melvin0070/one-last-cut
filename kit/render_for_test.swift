import CoreGraphics
import Foundation
import PDFKit

let input = URL(fileURLWithPath: CommandLine.arguments[1])
let output = URL(fileURLWithPath: CommandLine.arguments[2], isDirectory: true)
guard let document = PDFDocument(url: input) else { fatalError("Invalid PDF") }
var info: [[String: Any]] = []
let pixelsPerPoint = 10.0 * 25.4 / 72.0
for i in 0..<document.pageCount {
    guard let page = document.page(at: i), let ref = page.pageRef else {
        fatalError("Missing page \(i + 1)")
    }
    let box = ref.getBoxRect(.mediaBox)
    info.append(["width": box.width, "height": box.height,
                 "rotation": page.rotation, "text": page.string ?? ""])
    if i == 0 { continue }
    let width = Int((box.width * pixelsPerPoint).rounded())
    let height = Int((box.height * pixelsPerPoint).rounded())
    guard let ctx = CGContext(data: nil, width: width, height: height,
                              bitsPerComponent: 8, bytesPerRow: width,
                              space: CGColorSpaceCreateDeviceGray(), bitmapInfo: 0),
          let bytes = ctx.data else { fatalError("Cannot allocate raster") }
    ctx.setFillColor(gray: 1, alpha: 1)
    ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
    ctx.scaleBy(x: pixelsPerPoint, y: pixelsPerPoint)
    ctx.drawPDFPage(ref)
    var pgm = Data("P5\n\(width) \(height)\n255\n".utf8)
    pgm.append(bytes.assumingMemoryBound(to: UInt8.self), count: width * height)
    try pgm.write(to: output.appendingPathComponent("page-\(i + 1).pgm"))
}
let json = try JSONSerialization.data(withJSONObject: info)
FileHandle.standardOutput.write(json)
