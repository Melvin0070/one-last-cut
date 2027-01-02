package com.onelastcut.app

import android.app.Application

/**
 * The studio's own search without its clock. A busy computer can then not turn an answer into "undecided", and which
 * layout is found does not depend on its speed. The search still ends at the studio's limit of placements tried, so a
 * search too large for the product is undecided here as well.
 */
internal suspend fun solveUnhurried(input: TapeInput): List<LiveOption> = LivePlanning.solve(input, unhurried)

private val unhurried = LivePlanning.shop.run {
    copy(boardMillis = NO_HURRY, perOption = perOption.copy(millis = NO_HURRY), rankingMillis = NO_HURRY)
}

private const val NO_HURRY = 3_600_000L

internal fun unhurriedOrders(
    app: Application,
    studio: StudioStore,
    audit: PhotoAudit = StillAudit,
    checker: ClothChecker = ClothChecker(),
    heat: HeatGuard? = null,
) = LiveOrders(app, studio, audit, checker, ::solveUnhurried, heat)
