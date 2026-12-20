package app.mimi.player.ui.subtitles

import app.mimi.player.core.AiConfig
import app.mimi.player.core.Cue
import app.mimi.player.core.Job
import app.mimi.player.core.SettingsPatch
import app.mimi.player.core.SubtitleSource
import app.mimi.player.core.SubtitlesCore
import app.mimi.player.core.Track
import app.mimi.player.core.Work
import java.util.Locale

internal val languages = linkedMapOf(
    "auto" to "自动识别", "ja" to "日语", "en" to "英语", "ko" to "韩语", "zh" to "中文",
    "fr" to "法语", "de" to "德语", "es" to "西班牙语", "ru" to "俄语",
)

private const val whisper = "openai/whisper-large-v3"
private const val whisperOne = "openai/whisper-1"
private const val tencent = "tencent/hy-mt2-30b-a3b"
private const val qwen = "qwen/qwen3-235b-a22b-2507"

internal enum class ModelField(val label: String, val presets: List<String>) {
    Speech("识别模型", listOf(whisper, whisperOne)),
    Translation("翻译模型", listOf(tencent, qwen)),
    Fallback("备用翻译", listOf("", qwen, tencent));

    fun read(config: AiConfig) = when (this) {
        Speech -> config.sttModel
        Translation -> config.translationModel
        Fallback -> config.fallbackModel
    }

    fun set(config: AiConfig, id: String) = when (this) {
        Speech -> config.copy(sttModel = id)
        Translation -> config.copy(translationModel = id)
        Fallback -> config.copy(fallbackModel = id)
    }
}

internal fun modelName(id: String) = when (id) {
    whisper -> "Whisper large-v3"
    whisperOne -> "Whisper 1"
    tencent -> "腾讯 Hy-MT2"
    qwen -> "通义千问 235B"
    "" -> "关闭"
    else -> id
}

internal val modelPattern = Regex("""[\w.:-]+/[\w.:/-]+""")

internal fun AiConfig.patch(cost: String, key: String): SettingsPatch {
    val amount = cost.ifBlank { "0" }.toDoubleOrNull()
    require(amount != null && amount.isFinite()) { "请输入有效的费用暂停线" }
    return SettingsPatch(sttModel, translationModel, fallbackModel, language, output, bilingual, amount, glossary, key)
}

internal suspend fun SubtitlesCore.checkConnection(key: String, saved: (AiConfig) -> Unit) {
    if (key.isNotEmpty()) saved(saveConfig(SettingsPatch(apiKey = key)))
    check(checkKey().connected) { "连接检查没有返回有效信息，请重试" }
}

private val chineseName = Regex("""\.zh[.\s-]|\.chs\.|中文|中字|简中|繁中""", RegexOption.IGNORE_CASE)
private fun SubtitleSource.isChinese() = language == "zh" || chineseName.containsMatchIn(title)

internal data class Generation(val work: Work, val track: Track, val whole: Boolean) {
    val canTranslate = !whole && track.subtitles.any {
        it.language == "original" || !it.generated && !it.isChinese() && it.language != "bilingual"
    }
    val mode = when {
        whole -> "auto"
        canTranslate -> "translate"
        else -> "recognize"
    }

    fun missingCount() = work.tracks.count { t -> t.subtitles.none { it.isChinese() } }

    fun existing(jobs: List<Job>, config: AiConfig): Job? {
        if (whole) return null
        val matching = jobs.filter { it.workId == work.id && it.trackId == track.id }
        return matching.firstOrNull { it.status != "done" && it.status != "cancelled" }
            ?: matching.firstOrNull { job ->
                val used = job.config
                job.status == "done" && used != null &&
                    used.sttModel == config.sttModel && used.translationModel == config.translationModel &&
                    used.language == config.language && used.glossary == config.glossary &&
                    track.subtitles.any { it.generated && it.jobId == job.id }
            }
    }

    suspend fun start(core: SubtitlesCore, selected: String) =
        core.start(work.id, track.id, selected, whole)
}

internal fun searchCues(cues: List<Cue>, query: String): List<Cue> {
    val locale = Locale.getDefault()
    val term = query.trim().lowercase(locale)
    if (term.isEmpty()) return emptyList()
    return cues.asSequence().filter {
        (it.text + " " + it.original).lowercase(locale).contains(term)
    }.take(150).toList()
}

internal fun costLabel(cost: Double) = cost.toString().removeSuffix(".0")
