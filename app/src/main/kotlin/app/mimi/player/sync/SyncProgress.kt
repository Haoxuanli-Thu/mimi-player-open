package app.mimi.player.sync

import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.ceil

enum class Phase(val title: String) {
    QUEUED("等待同步"), CONNECT("连接电脑"), CATALOG("接收目录"), PARSE("读取目录"),
    MERGE("整理作品"), SAVE("保存资料库"), CLASSIFY("更新分类"), OFFLINE("检查离线文件"),
    RECORDS("更新字幕和订阅"), COMPLETE("同步完成"), FAILED("同步中断")
}

data class SyncProgress(
    val phase: Phase = Phase.QUEUED,
    val done: Long = 0,
    val total: Long = 1,
    val available: Int = 0,
    val tracks: Int = 0,
    val elapsedMs: Long = 0,
    val speed: Long = 0,
    val eta: Long? = null,
    val reason: String = "",
) {
    val running get() = phase != Phase.COMPLETE && phase != Phase.FAILED
    val percent get() = if (total > 0) (done * 100.0 / total).toInt().coerceIn(0, 100) else null
    // Each completed stage counts once. Rate and ETA below describe just the current stage.
    val overall: Int get() = when (phase) {
        Phase.QUEUED, Phase.FAILED -> 0
        Phase.COMPLETE -> 100
        else -> ((phase.ordinal - 1) * 100 + (percent ?: 0)) / Phase.RECORDS.ordinal
    }
    val bytes get() = phase == Phase.CATALOG
    val count get() = if (bytes) {
        if (total > 0) "${size(done)} / ${size(total)}" else "${size(done)} / 总量未知"
    } else if (phase == Phase.MERGE || phase == Phase.RECORDS) "$done / $total 部"
        else if (phase == Phase.QUEUED) "等待当前任务结束"
        else "已完成 ${phase.ordinal - 1} / ${Phase.RECORDS.ordinal} 步"
    val rate get() = if (speed == 0L) "" else if (bytes) "${size(speed)}/秒" else "$speed 部/秒"
    val summary get() = "$available 部作品 · $tracks 首曲目 · ${duration((elapsedMs + 999) / 1000)}"

    private fun size(n: Long) = if (n < 1024) "$n B" else if (n < 1048576) "${n / 1024} KB" else
        "${n / 1048576}.${n * 10 / 1048576 % 10} MB"
}

internal fun duration(seconds: Long) =
    if (seconds < 60) "${seconds} 秒" else "${seconds / 60} 分 ${seconds % 60} 秒"

internal fun syncReason(error: Exception): String = when (error) {
    is SocketException, is SocketTimeoutException, is UnknownHostException, is SSLException ->
        "连不上电脑，请检查网络和电脑端资料库"
    is IllegalStateException -> "无法保存资料库，请检查手机剩余空间"
    is IOException -> error.message?.takeIf { it.isNotEmpty() && it.first() in '一'..'鿿' }
        ?: "连接已中断，请检查电脑端和网络"
    else -> "目录读取失败，请在电脑端刷新资料库"
}

/** A single writer on the remote worker. Sample only the latest counters on each tick. */
internal class SyncMeter(private val start: Long) {
    private var phaseStart = start
    private var lastAdvance = start
    private var samples = 0
    private var state = SyncProgress()

    @Synchronized
    fun update(phase: Phase, done: Long, total: Long, now: Long) {
        if (phase != state.phase || done < state.done) {
            phaseStart = now
            samples = 0
        }
        if (phase != state.phase || state.done != done) {
            lastAdvance = now
            samples++
        }
        state = state.copy(phase = phase, done = done, total = total)
    }

    @Synchronized
    fun available(works: Int, tracks: Int) {
        state = state.copy(available = works, tracks = tracks)
    }

    @Synchronized
    fun finish(reason: String, now: Long) {
        state = if (reason.isEmpty()) state.copy(phase = Phase.COMPLETE, done = 1, total = 1)
            else state.copy(phase = Phase.FAILED, reason = reason)
        state = state.copy(elapsedMs = now - start)
    }

    @Synchronized
    fun sample(now: Long): SyncProgress {
        if (!state.running) return state
        val elapsed = now - phaseStart
        val speed = if (elapsed >= 1500 && samples >= 4 && now - lastAdvance < 2000)
            state.done * 1000 / elapsed else 0
        val eta = if (speed > 0 && state.total > state.done)
            ceil((state.total - state.done).toDouble() / speed).toLong() else null
        return state.copy(speed = speed, eta = eta)
    }
}
