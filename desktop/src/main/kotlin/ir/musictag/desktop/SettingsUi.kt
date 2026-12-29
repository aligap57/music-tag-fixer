@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ir.musictag.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.musictag.core.AdStripper
import ir.musictag.core.ShazamRateLimiter
import ir.musictag.core.TranslationLayout


@Composable
fun SettingsScreen(model: AppModel) {
    val c = MaterialTheme.colorScheme
    // Persist on every change (no separate Apply step).
    fun saved(block: () -> Unit) { block(); model.saveSettings() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 20.dp).widthIn(max = 860.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (model.canGoBack) BackButton({ model.goBack() }, label = null)
            Text(S.settings, style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(8.dp))

        SettingsCard(S.appearance) {
            Text(S.language, style = MaterialTheme.typography.bodyLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                FilterChip(I18n.lang == Lang.EN, { model.updateLanguage(Lang.EN) }, label = { Text("English") })
                FilterChip(I18n.lang == Lang.FA, { model.updateLanguage(Lang.FA) }, label = { Text("فارسی") })
            }
            Text(S.theme, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                listOf(ThemeMode.AMOLED to S.themeAmoled, ThemeMode.DARK to S.themeDark, ThemeMode.LIGHT to S.themeLight, ThemeMode.SYSTEM to S.themeSystem)
                    .forEach { (m, label) -> FilterChip(model.theme == m, { model.updateTheme(m) }, label = { Text(label) }) }
            }
            AccentColorSection(model)
        }

        SettingsCard(S.musicFolders) {
            if (model.folders.isEmpty()) Text(S.noFolders, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
            model.folders.toList().forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { model.removeFolder(f) }) { Icon(Icons.Filled.Close, S.remove) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { pickFolder(S.pickFolder)?.let { model.addFolder(it) } }) { Text(S.addFolder) }
                OutlinedButton(onClick = { model.reload() }) { Text(S.rescan) }
            }
            Spacer(Modifier.height(8.dp))
            Text(S.playlistFolderIs.format(model.playlists.folder()?.absolutePath ?: "—"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            TextButton(onClick = { pickFolder(S.choosePlaylistFolder)?.let { model.playlists.setFolder(it) } }) { Text(S.choosePlaylistFolder) }
        }

        SettingsCard(S.fixAndLyrics) {
            SwitchRow(S.writeLyrics, model.writeLyrics) { saved { model.writeLyrics = it } }
            SwitchRow(S.writeSylt, model.writeSylt, S.writeSyltSub) { saved { model.writeSylt = it } }
            SwitchRow(S.lrcInField, model.lrcInField, S.lrcInFieldSub) { saved { model.lrcInField = it } }
            SwitchRow(S.autoTranslate, model.autoTranslate, S.autoTranslateSub) { saved { model.autoTranslate = it } }
            Text(S.translateLayout, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(TranslationLayout.CONTINUATION to S.layoutContinuation, TranslationLayout.INLINE to S.layoutInline, TranslationLayout.DUPLICATE_STAMP to S.layoutDuplicate)
                    .forEach { (l, label) -> FilterChip(model.translateLayout == l, { saved { model.translateLayout = l } }, label = { Text(label) }) }
            }
            SwitchRow(S.renameOnFix, model.renameOnFix, S.renameOnFixSub) { saved { model.renameOnFix = it } }
            SwitchRow(S.fullScanLong, model.fullScanLong, S.fullScanLongSub) { saved { model.fullScanLong = it } }
        }

        SettingsCard(S.adsTitle) {
            SwitchRow(S.stripAds, model.stripAds, S.stripAdsSub) { saved { model.stripAds = it } }
            var rulesText by remember { mutableStateOf(model.adRules.joinToString("\n")) }
            val parsedOk = remember(rulesText) { badRules(rulesText) }
            OutlinedTextField(
                rulesText, { rulesText = it }, label = { Text(S.adRules) },
                textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp, max = 260.dp).trackTextFocus(),
                supportingText = { Text(if (parsedOk.isEmpty()) S.adRulesHelp else S.adRulesBad.format(parsedOk.joinToString(", "))) },
                isError = parsedOk.isNotEmpty(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = rulesText != model.adRules.joinToString("\n"), onClick = { saved { model.adRules = AdStripper.parseRules(rulesText) }; model.toast(S.saved) }) { Text(S.save) }
                OutlinedButton(onClick = { rulesText = AdStripper.DEFAULT_RULES.joinToString("\n") }) { Text(S.resetDefaults) }
                OutlinedButton(enabled = model.songs.isNotEmpty(), onClick = { model.cleanAds(model.songs.toList()) }) { Text(S.cleanAdsLibrary) }
            }
        }

        SettingsCard(S.shazamSpeed) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!model.manualEnabled, { saved { model.manualEnabled = false } }, label = { Text(S.auto) })
                FilterChip(model.manualEnabled, { saved { model.manualEnabled = true } }, label = { Text(S.manual) })
            }
            if (model.manualEnabled) {
                LabeledSlider(S.requests + ": ${model.manualBurst}", model.manualBurst.toFloat(), 1f, 10f, 8) { model.manualBurst = it.toInt() }
                LabeledSlider(S.windowSec + ": ${model.manualWindowSec}", model.manualWindowSec.toFloat(), 10f, 120f, 21) { model.manualWindowSec = it.toInt() }
                LabeledSlider(S.gapSec + ": " + "%.1f".format(model.manualGapSec), model.manualGapSec.toFloat(), 0f, 30f, 59) { model.manualGapSec = it.toDouble() }
                val m = ShazamRateLimiter.Manual(model.manualBurst, model.manualWindowSec * 1000L, (model.manualGapSec * 1000).toLong()).clamped()
                val perMin = 60_000.0 / maxOf(m.windowMs.toDouble() / m.burst, m.minGapMs.toDouble(), 1.0)
                Text(S.aboutRate.format("%.1f".format(perMin)), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                TextButton(onClick = { model.saveSettings(); model.toast(S.saved) }) { Text(S.save) }
            } else Text(S.autoSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
        }

        SettingsCard(S.keys) {
            Text(S.keysSub, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            KeyField(S.acoustid, model.keys.acoustIdKey) { model.keys = model.keys.copy(acoustIdKey = it) }
            KeyField(S.audd, model.keys.auddToken) { model.keys = model.keys.copy(auddToken = it) }
            KeyField(S.acrHost, model.keys.acrHost) { model.keys = model.keys.copy(acrHost = it) }
            KeyField(S.acrKey, model.keys.acrAccessKey) { model.keys = model.keys.copy(acrAccessKey = it) }
            KeyField(S.acrSecret, model.keys.acrSecret) { model.keys = model.keys.copy(acrSecret = it) }
            Button(onClick = { model.saveSettings(); model.toast(S.saved) }) { Text(S.save) }
        }

        SettingsCard(S.aboutDiag) {
            Text(S.versionLine.format(AppModel.APP_VERSION), style = MaterialTheme.typography.bodyLarge)
            val ff = remember { Ffmpeg.path() }
            Text(S.ffmpegLine.format(ff ?: S.notFoundShort), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Text(S.audioOutLine.format(model.player.audio.sinkName), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Text(S.crashLogLine.format(CrashLog.crashFile.absolutePath), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(onClick = { openFolder(CrashLog.dir) }) { Text(S.openLogs) }
                OutlinedButton(onClick = {
                    val t = CrashLog.lastCrash()
                    if (t == null) model.toast(S.noCrash) else model.error = ErrorInfo(S.lastCrash, t)
                }) { Text(S.lastCrash) }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Lines starting with "re:" whose pattern Java's regex engine rejects (they would be skipped). */
fun badRules(text: String): List<String> = AdStripper.parseRules(text).map { it.trim() }
    .filter { it.startsWith("re:", ignoreCase = true) }
    .filter { runCatching { Regex(it.substring(3).trim()) }.isFailure }

@Composable
private fun LabeledSlider(label: String, value: Float, min: Float, max: Float, steps: Int, onChange: (Float) -> Unit) {
    Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
    Slider(value, onChange, valueRange = min..max, steps = steps)
}

@Composable
private fun KeyField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp).trackTextFocus())
}

