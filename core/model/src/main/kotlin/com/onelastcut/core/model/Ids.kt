package com.onelastcut.core.model

import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class OrderId(val value: String)

@JvmInline
@Serializable
value class CaptureId(val value: String)

@JvmInline
@Serializable
value class SurveyId(val value: String)

/** Marker id, 0 to 5 on the version 1 table. */
@JvmInline
@Serializable
value class TagId(val value: Int)

/** Every copy of a piece has its own id: a patti cut four times is four pieces. */
@JvmInline
@Serializable
value class PieceId(val value: String)

/** One straight edge of the cloth as read, named by the reader that found it. */
@JvmInline
@Serializable
value class ClothEdgeId(val value: String)

@JvmInline
@Serializable
value class FlawId(val value: String)

@JvmInline
@Serializable
value class VariantId(val value: String)

/** A join named by the garment template, for example `cb_seam`. */
@JvmInline
@Serializable
value class JoinId(val value: String)

/** A border placement named by the garment template, for example `sleeve_hem`. */
@JvmInline
@Serializable
value class BorderChoice(val value: String)

/** Signing key id: 16 lowercase hex characters. */
@JvmInline
@Serializable
value class KeyId(val value: String)

/** 64 lowercase hex characters. */
@JvmInline
@Serializable
value class Sha256(val hex: String)

/** Path relative to the app-private files directory. */
@JvmInline
@Serializable
value class FileRef(val path: String)
