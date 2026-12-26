package com.onelastcut.speech

import com.onelastcut.core.model.SpokenText

/**
 * Renders the drafter's `draft.*` refusal and warning keys. They carry no arguments: the field they belong to
 * travels beside them in `FieldError` or `DraftWarning`, and the screen names it.
 */
fun renderDraftText(text: SpokenText): MarkingTextResult {
    val pair = draftTexts[text.textKey] ?: return MarkingTextResult.UnsupportedKey(text.textKey)
    text.args.keys.minOrNull()?.let { return MarkingTextResult.IncorrectArguments(text.textKey, it) }
    return MarkingTextResult.Rendered(pair.first, pair.second)
}

/** Every key the drafter can emit today. Hindi lines are drafts for a native-speaker tailor (0016, O3). */
internal val draftTexts: Map<String, Pair<String, String>> = mapOf(
    "draft.unknown" to ("This garment pattern is not on this phone." to "यह पैटर्न इस फ़ोन में नहीं है।"),
    "draft.unsupported" to
        ("This choice is not available for this pattern." to "यह विकल्प इस पैटर्न के लिए उपलब्ध नहीं है।"),
    "draft.range" to ("This value is outside the allowed range." to "यह नाप तय सीमा से बाहर है।"),
    "draft.allowance_required" to
        ("Enter the seam allowance for this edge." to "इस किनारे का सीम अलाउंस डालिए।"),
    "draft.box_join_unsupported" to
        ("Box cut cannot be combined with a join." to "बॉक्स कट के साथ जोड़ नहीं लगा सकते।"),
    "draft.box_border_unsupported" to
        ("This border cannot sit on a box cut piece." to "बॉक्स कट पीस पर यह बॉर्डर नहीं आ सकता।"),
    "draft.box_border_unavailable" to (
        "In box cut this piece loses its border edge." to "बॉक्स कट में इस पीस का बॉर्डर वाला किनारा नहीं रहेगा।"
        ),
    "draft.duplicate_id" to
        ("Two pieces have the same name. Check the pattern." to "दो पीस का एक ही नाम है। पैटर्न जाँचिए।"),
    "draft.geometry" to (
        "These measurements do not make a valid piece. Check the numbers." to
            "इन नापों से सही पीस नहीं बनता। नाप दोबारा जाँचिए।"
        ),
    "draft.measurement.required" to ("This measurement is needed." to "यह नाप ज़रूरी है।"),
    "draft.measurement.non_finite" to ("This measurement is not a number." to "यह नाप संख्या नहीं है।"),
    "draft.measurement.range" to
        ("This measurement is outside the usual range." to "यह नाप सामान्य सीमा से बाहर है।"),
    "draft.measurement.rule_invalid" to
        ("This measurement could not be checked." to "यह नाप जाँचा नहीं जा सका।"),
    "draft.waist_bust" to
        ("Waist is more than bust plus 6 inches. Check both." to "वेस्ट, बस्ट से 6 इंच से ज़्यादा है। दोनों जाँचिए।"),
    "draft.shoulder_bust" to
        ("Shoulder must be less than half the bust." to "शोल्डर, बस्ट के आधे से कम होना चाहिए।"),
    "draft.neck_width" to
        ("Shoulder is too narrow for the neck." to "नेक के लिए शोल्डर बहुत छोटा है।"),
    "draft.neck_depth" to
        ("Neck depth must be less than blouse length." to "नेक की गहराई ब्लाउज़ की लंबाई से कम होनी चाहिए।"),
    "draft.sleeve_cap" to
        (
            "Sleeve is too short: the hem must be 1 inch below the cap." to
                "स्लीव बहुत छोटी है: हेम कैप से 1 इंच नीचे होना चाहिए।"
            ),
    "draft.sleeve_flare" to (
        "Sleeve is wider at the hem than at the underarm." to
            "स्लीव हेम पर अंडरआर्म से ज़्यादा चौड़ी है।"
        ),
    "draft.no_apex" to (
        "Bust is outside the bust point table. Place the dart by hand." to
            "बस्ट, बस्ट पॉइंट टेबल से बाहर है। डार्ट हाथ से लगाइए।"
        ),
    "draft.apex_distance" to (
        "The distance between bust points does not fit the bust, waist and shoulder. Check it." to
            "बस्ट पॉइंट के बीच की दूरी बस्ट, वेस्ट और शोल्डर से मेल नहीं खाती। नाप जाँचिए।"
        ),
    "draft.apex_height" to (
        "Shoulder to bust point does not fit the armhole and blouse length. Check it." to
            "शोल्डर से बस्ट पॉइंट का नाप आर्महोल और ब्लाउज़ की लंबाई से मेल नहीं खाता। नाप जाँचिए।"
        ),
    "draft.nudge.large" to (
        "This adjustment moves a point more than 2 inches. Check it before cutting." to
            "यह बदलाव पॉइंट को 2 इंच से ज़्यादा हिलाता है। काटने से पहले जाँचिए।"
        ),
    "draft.nudge.step" to (
        "Move points in eighth-inch steps, up to 12 inches." to
            "पॉइंट को एक बटा आठ इंच के कदमों में, 12 इंच तक हिलाइए।"
        ),
    "draft.nudge.unknown_point" to
        ("This point is not on this piece." to "यह पॉइंट इस पीस पर नहीं है।"),
    "draft.nudge.unsupported_point" to (
        "Only points on the seam line can be moved." to "सिर्फ़ सीम लाइन वाले पॉइंट हिलाए जा सकते हैं।"
        ),
    "draft.nudge.duplicate" to
        ("This point already has an adjustment." to "इस पॉइंट पर पहले से बदलाव है।"),
)
