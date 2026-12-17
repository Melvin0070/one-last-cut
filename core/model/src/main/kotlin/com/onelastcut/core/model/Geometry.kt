package com.onelastcut.core.model

import kotlinx.serialization.Serializable

// Frames (system architecture, "Coordinate frames"):
//   image  px, the still as captured; never leaves vision:capture and vision:rectify
//   table  mm, origin at tag 0's centre, x along the long side
//   cloth  origin where the confirmed reference edges meet, x along the selvedge, which is the grain
//   seam   a piece's own drafting frame: origin at the top of the fold edge, x away from the fold, y down the length
// A type states its frame wherever more than one is possible.

@Serializable
data class PointMm(val x: Mm, val y: Mm)

@Serializable
data class VecMm(val dx: Mm, val dy: Mm)

@Serializable
data class PointUm(val x: Um, val y: Um)

@Serializable
data class VecUm(val dx: Um, val dy: Um)

@Serializable
data class LineUm(val from: PointUm, val to: PointUm)

@Serializable
data class RectUm(val x: Um, val y: Um, val width: Um, val height: Um)

/** A simple closed ring. The closing vertex is not repeated. */
@Serializable
data class Polygon(val vertices: List<PointMm>)

/** A simple closed ring in whole micrometres. The closing vertex is not repeated. */
@Serializable
data class PolygonUm(val vertices: List<PointUm>)

/** `uncertainty[i]` belongs to the segment from vertex `i` to the next one. It excludes the base guard. */
@Serializable
data class UncertainPolygon(val vertices: List<PointMm>, val uncertainty: List<Mm>)

/** Row-major 3 × 3 projective transform. */
@Serializable
data class Homography(val rowMajor: List<Double>)

/** Reflection (about the x axis, when set), then rotation, then translation. */
@Serializable
data class Rigid2D(val rotationDeg: Double, val translation: VecMm, val reflected: Boolean = false)

/** An axis of the frame the owner is expressed in: cloth frame for a cloth record, seam frame for a piece. */
@Serializable
enum class Axis { X, Y }

@Serializable
enum class Turn { DEG_0, DEG_90, DEG_180, DEG_270 }
