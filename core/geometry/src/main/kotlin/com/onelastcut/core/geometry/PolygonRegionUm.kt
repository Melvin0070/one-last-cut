package com.onelastcut.core.geometry

import com.onelastcut.core.model.PolygonUm

/**
 * One outer ring with zero or more holes, in a common frame. Callers provide simple rings with
 * disjoint holes strictly inside the outer ring. This type does not validate topology or require a winding.
 */
data class PolygonRegionUm(val outer: PolygonUm, val holes: List<PolygonUm> = emptyList())
