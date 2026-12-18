package com.onelastcut.vision.capture

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.onelastcut.core.model.Mm
import java.text.NumberFormat
import java.text.ParsePosition

/** The host owns navigation to the anchor capture and saving its accepted result. */
@Composable
fun TableSurveyScreen(onRequestAnchor: (SurveyResult.Solved) -> Unit, modifier: Modifier = Modifier) {
    var entries by rememberSaveable { mutableStateOf(ArrayList(List(tableTags.size + TagPair.entries.size) { "" })) }
    var extra by rememberSaveable { mutableStateOf(false) }
    var previouslyInconsistent by rememberSaveable { mutableStateOf(false) }
    var supplement by rememberSaveable { mutableStateOf(false) }
    var result by remember { mutableStateOf<SurveyResult?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { NumberFormat.getNumberInstance(locale).apply { isGroupingUsed = false } }

    fun update(index: Int, value: String) {
        entries = ArrayList(entries).apply { this[index] = value }
        result = null
    }

    fun reading(index: Int): Mm {
        val text = entries[index].trim()
        val position = ParsePosition(0)
        val number = format.parse(text, position)
        return Mm(if (number != null && position.index == text.length) number.toDouble() else Double.NaN)
    }

    val pairs = TagPair.entries.filter { extra || !it.optional }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.survey_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.survey_instructions))
        tableTags.forEach { tag ->
            MmField(entries[tag.value], { update(tag.value, it) }, stringResource(R.string.survey_bar, tag.value))
        }
        for (pair in pairs) {
            val index = tableTags.size + pair.ordinal
            SurveyDiagram(pair)
            val label = stringResource(R.string.survey_pair, pair.first.value, pair.second.value)
            MmField(entries[index], { update(index, it) }, label)
        }
        when (val current = result) {
            is SurveyResult.Refused -> Text(refusalText(current), color = MaterialTheme.colorScheme.error)
            is SurveyResult.Solved -> Text(stringResource(R.string.survey_unsaved))
            null -> Unit
        }
        Button(onClick = {
            val next = solveSurvey(
                SurveyInput(
                    pairs.associateWith { reading(tableTags.size + it.ordinal) },
                    tableTags.associateWith { reading(it.value) },
                ),
            )
            result = next
            when {
                next is SurveyResult.Solved -> {
                    previouslyInconsistent = false
                    supplement = false
                }
                !extra && next is SurveyResult.Refused && next.action is SurveyAction.ReMeasure -> {
                    supplement = previouslyInconsistent
                    previouslyInconsistent = true
                }
            }
        }) { Text(stringResource(R.string.survey_check)) }
        if (supplement && !extra) {
            TextButton(onClick = {
                extra = true
                result = null
            }) { Text(stringResource(R.string.survey_extra)) }
        }
        val solved = result as? SurveyResult.Solved
        if (solved != null) {
            Button(onClick = { onRequestAnchor(solved) }) { Text(stringResource(R.string.survey_anchor)) }
        }
    }
}

@Composable
private fun MmField(value: String, onValueChange: (String) -> Unit, label: String) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}

@Composable
private fun SurveyDiagram(pair: TagPair) {
    val description = stringResource(R.string.survey_diagram, pairLabel(pair))
    val line = MaterialTheme.colorScheme.primary
    val tagColor = MaterialTheme.colorScheme.secondaryContainer
    Box(Modifier.fillMaxWidth().height(84.dp).semantics { contentDescription = description }) {
        Canvas(Modifier.matchParentSize()) {
            fun at(tag: Int) = Offset(
                (0.15f + (tag % 3) * 0.35f) * size.width,
                (if (tag < 3) 0.75f else 0.25f) * size.height,
            )
            drawLine(line, at(pair.first.value), at(pair.second.value), strokeWidth = 3.dp.toPx())
            tableTags.forEach { drawCircle(tagColor, radius = 15.dp.toPx(), center = at(it.value)) }
        }
        tableTags.forEach { tag ->
            val x = (tag.value % 3 - 1) * 0.75f
            val y = if (tag.value < 3) 0.7f else -0.7f
            Text("T${tag.value}", Modifier.align(BiasAlignment(x, y)))
        }
    }
}

private fun pairLabel(pair: TagPair) = "T${pair.first.value}–T${pair.second.value}"

@Composable
private fun refusalText(refusal: SurveyResult.Refused): String = when (val action = refusal.action) {
    is SurveyAction.EnterDistance -> stringResource(R.string.survey_enter, pairLabel(action.pair))
    is SurveyAction.EnterCheckBar ->
        stringResource(R.string.survey_enter, stringResource(R.string.survey_bar, action.tag.value))
    is SurveyAction.Reprint ->
        stringResource(R.string.survey_reprint, action.tag.value, (refusal.cause as SurveyCause.PrintScale).percent)
    is SurveyAction.ReMeasure ->
        stringResource(R.string.survey_remeasure, action.group.pairs().joinToString(", ", transform = ::pairLabel))
    is SurveyAction.ReMeasureReading -> stringResource(R.string.survey_remeasure, pairLabel(action.pair))
    SurveyAction.CheckLayout -> stringResource(R.string.survey_layout)
}
