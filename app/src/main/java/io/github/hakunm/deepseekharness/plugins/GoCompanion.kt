package io.github.hakunm.deepseekharness.plugins

import android.content.Context
import io.github.hakunm.deepseekharness.local.LocalMessage
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.ZoneId

/** Android port of dsh-pet affinity/treats rules. No conversation text or API keys are stored. */
@Serializable data class GoCare(
    val name: String = "", val points: Long = 0, val treats: Int = 0, val turns: Long = 0,
    val lastPet: Long = 0, val lastFeed: Long = 0, val grantAt: Long = 0, val grantTurns: Long = 0,
    val hidden: Boolean = false, val size: Int = 104, val live2d: String? = null,
) {
    fun rank(): String = listOf(0L to "幼鲸", 25L to "伙伴", 50L to "挚友", 80L to "深海羁绊", 200L to "心有灵犀", 500L to "传说羁绊", 2000L to "神话羁绊", 10000L to "永恒之契", 100000L to "鲸生共渡").last { points >= it.first }.second
    fun settle(now: Long): GoCare {
        val anchor = if (grantAt == 0L) now else grantAt
        val time = ((now - anchor).coerceAtLeast(0) / 18_000_000)
        val work = (turns - grantTurns).coerceAtLeast(0) / 30
        return copy(treats = (treats.toLong() + time + work).coerceIn(0, 20).toInt(), grantAt = anchor + time * 18_000_000, grantTurns = grantTurns + work * 30)
    }
    fun interact(feed: Boolean, now: Long): GoCare {
        val s = settle(now)
        val last = if (feed) s.lastFeed else s.lastPet
        val cooldown = if (feed) 30_000 else 10_000
        require(last == 0L || now - last >= cooldown) { "稍等 ${((cooldown - (now - last)).coerceAtLeast(0) + 999) / 1000} 秒再${if (feed) "喂食" else "摸头"}" }
        require(!feed || s.treats > 0) { "小鱼干不足：每完成 30 轮或陪伴 5 小时获得 1 条，上限 20 条" }
        return s.copy(points = (s.points + if (feed) 5 else 1).coerceAtMost(999_999_999), treats = s.treats - if (feed) 1 else 0,
            lastPet = if (feed) s.lastPet else now, lastFeed = if (feed) now else s.lastFeed)
    }
}

@Serializable data class GoPrice(val input: String = "", val cached: String = "", val output: String = "", val currency: String = "CNY", val exchange: String = "1") {
    fun validate() {
        require(currency in listOf("CNY", "USD"))
        listOf(input, cached, output, exchange).forEach { require(it.length <= 24 && it.toBigDecimalOrNull()?.let { n -> n >= BigDecimal.ZERO && n <= BigDecimal("1000000") && n.scale() <= 8 } == true) { "请输入有效非负单价（最多 8 位小数）" } }
        require(exchange.toBigDecimal() > BigDecimal.ZERO)
    }
    fun cost(inputTokens: Long?, cachedTokens: Long?, outputTokens: Long?): String? {
        if (inputTokens == null || outputTokens == null || cachedTokens == null) return null
        validate()
        val cachedCount = cachedTokens.coerceIn(0, inputTokens)
        val sum = (inputTokens - cachedCount).toBigDecimal() * input.toBigDecimal() + cachedCount.toBigDecimal() * cached.toBigDecimal() + outputTokens.toBigDecimal() * output.toBigDecimal()
        return (sum.divide(BigDecimal(1_000_000), 12, RoundingMode.HALF_UP) * if (currency == "USD") exchange.toBigDecimal() else BigDecimal.ONE).setScale(8, RoundingMode.HALF_UP).toPlainString()
    }
}
@Serializable data class GoLedgerEntry(val key: String, val at: Long, val provider: String, val model: String,
    val input: Long? = null, val cached: Long? = null, val output: Long? = null, val total: Long? = null,
    val costCny: String? = null, val status: String = "completed", val incomplete: Boolean = false)
@Serializable data class GoBalanceDay(val account: String, val day: String, val currency: String, val first: Long, val last: Long,
    val balance: String, val decrease: String = "0", val increase: String = "0")
@Serializable data class GoCompanionState(val since: Long = System.currentTimeMillis(), val pets: Map<String, GoCare> = emptyMap(),
    val prices: Map<String, GoPrice> = emptyMap(), val budgetCny: String = "0", val lowBalanceCny: String = "0",
    val entries: List<GoLedgerEntry> = emptyList(), val balances: List<GoBalanceDay> = emptyList(),
    val themes: Map<String, GoThemeSettings> = emptyMap())

@Serializable data class GoThemeSettings(
    val media: String? = null, val motion: String? = null, val opacity: Float = 0.28f,
)

class GoCompanion private constructor(context: Context) {
    private val disk = File(context.filesDir, "go-companion.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable = MutableStateFlow(GoCompanionState())
    val state = mutable.asStateFlow()
    val error = MutableStateFlow<String?>(null)
    private val initialized = CompletableDeferred<Unit>()
    init { scope.launch {
        try { if (disk.exists()) mutable.value = GoPluginFormat.json.decodeFromString(disk.inputStream().use { GoPluginFormat.read(it, 16 * 1024 * 1024) }.toString(Charsets.UTF_8)) }
        catch (e: Exception) { error.value = "伴侣数据读取失败，原文件已保留：${e.message}" }
        finally { initialized.complete(Unit) }
    } }
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private suspend fun update(block: (GoCompanionState) -> GoCompanionState) = withContext(Dispatchers.IO) {
        initialized.await(); check(error.value == null) { error.value!! }
        mutex.lock()
        try {
            val next = block(mutable.value)
            if (next != mutable.value) {
                val bytes = GoPluginFormat.json.encodeToString(next).toByteArray()
                require(bytes.size <= 16 * 1024 * 1024) { "伴侣存储空间已满，请导出账本" }
                val temp = File(disk.parentFile, disk.name + ".pending")
                java.io.FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
                Files.move(temp.toPath(), disk.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                mutable.value = next
            }
        } finally { mutex.unlock() }
    }
    suspend fun care(id: String, change: (GoCare) -> GoCare) = update { s -> s.copy(pets = s.pets + (id to change((s.pets[id] ?: GoCare()).settle(System.currentTimeMillis())))) }
    suspend fun interact(id: String, feed: Boolean) = care(id) { it.interact(feed, System.currentTimeMillis()) }
    suspend fun price(key: String, price: GoPrice) { price.validate(); update { it.copy(prices = it.prices + (key to price)) } }
    suspend fun budget(amount: String, low: String) {
        listOf(amount, low).forEach { require(it.length <= 20 && it.toBigDecimalOrNull()?.let { n -> n >= BigDecimal.ZERO && n <= BigDecimal(1_000_000) } == true) { "金额无效" } }
        update { it.copy(budgetCny = amount, lowBalanceCny = low) }
    }
    suspend fun theme(id: String, change: (GoThemeSettings) -> GoThemeSettings) = update { s ->
        val next = change(s.themes[id] ?: GoThemeSettings())
        require(next.opacity.isFinite() && next.opacity in 0f..0.4f) { "背景透明度需为 0–0.4" }
        s.copy(themes = s.themes + (id to next))
    }
    suspend fun export(): String { initialized.await(); check(error.value == null); return GoPluginFormat.json.encodeToString(state.value) }
    fun observeLocal(session: String?, messages: List<LocalMessage>, active: List<GoPlugin>) {
        if (session == null || active.none { it.pet != null }) return
        val index = messages.indexOfLast { it.role == "user" }; if (index < 0) return
        val user = messages[index]; val at = user.timestampMillis ?: return
        val last = messages.lastOrNull() ?: return
        if (last.role != "assistant" || last.runStatus !in listOf("completed", "failed", "stopped")) return
        val u = last.usage
        val key = GoPluginFormat.sha256("$session/$index/$at".toByteArray())
        scope.launch { runCatching { update { s ->
            if (at < s.since || s.entries.any { it.key == key }) return@update s
            val provider = u?.provider.orEmpty(); val model = u?.model.orEmpty()
            val price = s.prices[priceKey(provider, model)]
            val row = GoLedgerEntry(key, at, provider, model, u?.input, u?.cacheRead, u?.output, u?.total,
                price?.cost(u?.input, u?.cacheRead, u?.output), last.runStatus!!, u?.incomplete != false)
            val pets = s.pets.toMutableMap()
            if (last.runStatus == "completed") active.filter { it.pet != null }.forEach { p ->
                val pet = pets[p.id] ?: GoCare()
                pets[p.id] = pet.copy(points = (pet.points + 1).coerceAtMost(999_999_999), turns = pet.turns + 1).settle(System.currentTimeMillis())
            }
            s.copy(pets = pets, entries = (s.entries + row).takeLast(10_000))
        } }.onFailure { error.value = "伴侣记账失败：${it.message}" } }
    }
    suspend fun observeBalance(account: String, currency: String, balance: String, now: Long = System.currentTimeMillis()) = update { s ->
        val day = day(now); val old = s.balances.find { it.account == account && it.day == day && it.currency == currency }
        val delta = old?.balance?.toBigDecimal()?.minus(balance.toBigDecimal()) ?: BigDecimal.ZERO
        val row = GoBalanceDay(account, day, currency, old?.first ?: now, now, balance,
            ((old?.decrease ?: "0").toBigDecimal() + delta.max(BigDecimal.ZERO)).toPlainString(),
            ((old?.increase ?: "0").toBigDecimal() + delta.negate().max(BigDecimal.ZERO)).toPlainString())
        s.copy(balances = (s.balances.filterNot { it.account == account && it.day == day && it.currency == currency } + row).takeLast(1500))
    }
    companion object {
        fun day(at: Long): String = Instant.ofEpochMilli(at).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString()
        fun priceKey(provider: String, model: String) = "$provider\n$model"
        @Volatile private var instance: GoCompanion? = null
        fun get(context: Context): GoCompanion = instance ?: synchronized(this) { instance ?: GoCompanion(context.applicationContext).also { instance = it } }
    }
}
