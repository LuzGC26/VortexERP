package com.vortex.erp.ai

import com.vortex.erp.data.entity.MovementType
import com.vortex.erp.data.entity.Product
import com.vortex.erp.data.repository.VortexRepository
import com.vortex.erp.util.DateUtils
import com.vortex.erp.util.Money
import com.vortex.erp.util.Prefs
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Asistente IA de Vortex ERP.
 * Usa la API Flask (Retrofit) si hay URL configurada; si no hay conexión,
 * utiliza el motor analítico local (offline) con los datos de Room.
 */
class AiService(private val repo: VortexRepository, private val prefs: Prefs) {

    private fun api(): AiApi? = prefs.aiServerUrl.trim().takeIf { it.startsWith("http") }?.let {
        runCatching { AiApi.create(it) }.getOrNull()
    }

    suspend fun buildContext(): AnalyzeRequest {
        val from = DateUtils.daysAgo(29)
        val sold = repo.productSalesSince(from).associateBy { it.productId }
        return AnalyzeRequest(
            business = prefs.businessName,
            cash = repo.balance(),
            products = repo.productList().map {
                ProductDto(it.id, it.name, it.price, it.cost, it.stock, it.minStock, sold[it.id]?.qty ?: 0)
            },
            sales = repo.salesSince(from).map { SaleDto(it.timestamp, it.total, it.profit) },
            movements = repo.movementsSince(from).map { MovementDto(it.timestamp, it.type, it.category, it.amount) }
        )
    }

    suspend fun analyze(): AiReport {
        val ctx = buildContext()
        api()?.let { api ->
            runCatching { api.analyze(ctx) }.getOrNull()?.let { r ->
                if (r.alerts != null) return AiReport(r.summary ?: "", r.alerts, r.projection_30d ?: 0.0, "Servidor IA (Flask)")
            }
        }
        return localAnalyze(ctx)
    }

    fun localAnalyze(ctx: AnalyzeRequest): AiReport {
        val alerts = mutableListOf<AiAlert>()
        val sales = ctx.sales
        val income = sales.sumOf { it.total }
        val grossProfit = sales.sumOf { it.profit }
        val expenses = ctx.movements.filter { it.type == MovementType.EXPENSE }.sumOf { it.amount }
        val adjustments = ctx.movements.filter { it.category == "Ajuste de caja" && it.type == MovementType.EXPENSE }.sumOf { it.amount }
        val activeDays = max(1, sales.map { DateUtils.date(it.timestamp) }.distinct().size)
        val dailyAvg = income / activeDays
        val projection = projectNext30(sales)

        // 1. Fugas de efectivo
        if (expenses > grossProfit && expenses > 0) {
            alerts += AiAlert("CRITICAL", "Fuga de capital detectada",
                "En los últimos 30 días tus gastos (${Money.f(expenses)}) superan tu ganancia bruta (${Money.f(grossProfit)}). " +
                        "Estás perdiendo ${Money.f(expenses - grossProfit)}. Revisa los gastos de mayor peso.")
        }
        if (adjustments > 0) {
            alerts += AiAlert("CRITICAL", "Faltantes en caja",
                "Se registraron faltantes por ${Money.f(adjustments)} en cortes de caja. Verifica cobros y cambio entregado.")
        }
        val byCat = ctx.movements.filter { it.type == MovementType.EXPENSE }.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }
        byCat.maxByOrNull { it.value }?.let { (cat, v) ->
            if (expenses > 0 && v / expenses > 0.45 && byCat.size > 1)
                alerts += AiAlert("WARNING", "Gasto dominante: $cat", "La categoría \"$cat\" representa ${(v / expenses * 100).roundToInt()}% de tus gastos (${Money.f(v)}).")
        }

        // 2. Reabastecimiento
        ctx.products.filter { it.stock <= 0 }.forEach {
            alerts += AiAlert("CRITICAL", "Agotado: ${it.name}", "No tienes existencias. Cada día sin stock es venta perdida.")
        }
        ctx.products.filter { it.stock in 1..it.min_stock }.forEach { p ->
            val perDay = p.sold_30d / 30.0
            val daysLeft = if (perDay > 0) (p.stock / perDay).roundToInt() else -1
            val suggest = max(p.min_stock * 2, (perDay * 14).roundToInt()) - p.stock
            alerts += AiAlert("WARNING", "Surtir: ${p.name}",
                "Quedan ${p.stock} pzas" + (if (daysLeft >= 0) " (≈$daysLeft días de venta)" else "") +
                        ". Sugerencia: comprar ${max(suggest, 1)} unidades.")
        }

        // 3. Productos estancados
        val stagnant = ctx.products.filter { it.sold_30d == 0 && it.stock > 0 }
        if (stagnant.isNotEmpty() && sales.isNotEmpty()) {
            val capital = stagnant.sumOf { it.cost * it.stock }
            alerts += AiAlert("WARNING", "Productos estancados (${stagnant.size})",
                stagnant.take(5).joinToString { it.name } + " no se han vendido en 30 días. Tienes ${Money.f(capital)} de capital detenido. Considera una promoción.")
        }

        // 4. Márgenes bajos
        ctx.products.filter { it.price > 0 && (it.price - it.cost) / it.price < 0.12 }.forEach {
            alerts += AiAlert("WARNING", "Margen bajo: ${it.name}",
                "Solo ganas ${Money.f(it.price - it.cost)} por pieza (${((it.price - it.cost) / it.price * 100).roundToInt()}%). Evalúa subir el precio.")
        }
        ctx.products.filter { it.price < it.cost }.forEach {
            alerts += AiAlert("CRITICAL", "Vendes con pérdida: ${it.name}", "El precio (${Money.f(it.price)}) es menor al costo (${Money.f(it.cost)}).")
        }

        // 5. Lo positivo
        ctx.products.maxByOrNull { it.sold_30d }?.takeIf { it.sold_30d > 0 }?.let {
            alerts += AiAlert("SUCCESS", "Producto estrella: ${it.name}", "${it.sold_30d} piezas vendidas en 30 días. Mantén siempre existencia.")
        }
        if (sales.isNotEmpty()) {
            alerts += AiAlert("INFO", "Proyección de ventas", "Con un promedio de ${Money.f(dailyAvg)} por día activo, se proyectan ${Money.f(projection)} en los próximos 30 días.")
        } else {
            alerts += AiAlert("INFO", "Sin ventas suficientes", "Registra ventas en el Punto de Venta para que pueda analizar tu negocio.")
        }

        val critical = alerts.count { it.alertLevel == AlertLevel.CRITICAL }
        val summary = buildString {
            append("Últimos 30 días: ventas ${Money.f(income)}, ganancia bruta ${Money.f(grossProfit)}, gastos ${Money.f(expenses)}. ")
            append("Utilidad neta: ${Money.f(grossProfit - expenses)}. ")
            append(if (critical > 0) "Hay $critical alerta(s) urgente(s)." else "Sin alertas urgentes.")
        }
        val order = listOf(AlertLevel.CRITICAL, AlertLevel.WARNING, AlertLevel.SUCCESS, AlertLevel.INFO)
        return AiReport(summary, alerts.sortedBy { order.indexOf(it.alertLevel) }, projection, "Motor IA local (offline)")
    }

    private fun projectNext30(sales: List<SaleDto>): Double {
        if (sales.isEmpty()) return 0.0
        // Regresión lineal sobre ventas diarias de los últimos 30 días
        val start = DateUtils.daysAgo(29)
        val daily = DoubleArray(30)
        sales.forEach { s ->
            val idx = ((s.timestamp - start) / DateUtils.DAY).toInt()
            if (idx in 0..29) daily[idx] += s.total
        }
        val firstIdx = daily.indexOfFirst { it > 0 }.coerceAtLeast(0)
        val ys = daily.copyOfRange(firstIdx, 30)
        val n = ys.size
        if (n < 3) return ys.average() * 30
        val xm = (n - 1) / 2.0
        val ym = ys.average()
        var num = 0.0; var den = 0.0
        ys.forEachIndexed { i, y -> num += (i - xm) * (y - ym); den += (i - xm) * (i - xm) }
        val slope = if (den == 0.0) 0.0 else num / den
        var total = 0.0
        for (k in n until n + 30) total += max(0.0, ym + slope * (k - xm))
        return total
    }

    /** Simulación "¿Qué pasa si subo o bajo este precio?" con elasticidad-precio estimada. */
    fun simulatePrice(p: Product, sold30: Int, newPrice: Double, elasticity: Double = -1.3): String {
        val baseQty = if (sold30 > 0) sold30.toDouble() else 10.0
        val change = (newPrice - p.price) / p.price
        val newQty = max(0.0, baseQty * (1 + elasticity * change))
        val curProfit = baseQty * (p.price - p.cost)
        val newProfit = newQty * (newPrice - p.cost)
        val diff = newProfit - curProfit
        return buildString {
            append("Simulación para ${p.name}\n\n")
            append("Precio actual: ${Money.f(p.price)} → nuevo: ${Money.f(newPrice)} (${if (change >= 0) "+" else ""}${(change * 100).roundToInt()}%)\n")
            append("Ventas estimadas/mes: ${baseQty.roundToInt()} → ${newQty.roundToInt()} pzas\n")
            append("Ganancia mensual: ${Money.f(curProfit)} → ${Money.f(newProfit)}\n\n")
            when {
                newPrice < p.cost -> append("No recomendado: el nuevo precio está por debajo del costo (${Money.f(p.cost)}). Perderías dinero en cada venta.")
                diff > 0 -> append("Recomendado: ganarías ${Money.f(diff)} más al mes.")
                abs(diff) < 1 -> append("Impacto neutro en tus ganancias.")
                else -> append("No recomendado: dejarías de ganar ${Money.f(-diff)} al mes.")
            }
            if (sold30 == 0) append("\n\n(Sin historial de ventas: se asumió una base de 10 piezas/mes.)")
        }
    }

    suspend fun ask(question: String): String {
        val ctx = buildContext()
        api()?.let { api ->
            runCatching { api.chat(ChatRequest(question, ctx)) }.getOrNull()?.answer?.let { if (it.isNotBlank()) return it }
        }
        return localAnswer(question, ctx)
    }

    private fun norm(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    private suspend fun localAnswer(question: String, ctx: AnalyzeRequest): String {
        val q = norm(question)
        val report = localAnalyze(ctx)
        val products = repo.productList()

        // Simulación de precio: "que pasa si subo el refresco a 20"
        if ((q.contains("subo") || q.contains("bajo") || q.contains("precio") || q.contains("simula")) ) {
            val p = products.firstOrNull { prod -> norm(prod.name).split(" ").any { w -> w.length > 3 && q.contains(w) } }
            val num = Regex("(\\d+(?:[.,]\\d+)?)").findAll(q).map { it.value.replace(',', '.').toDouble() }.lastOrNull()
            if (p != null) {
                val sold = ctx.products.firstOrNull { it.id == p.id }?.sold_30d ?: 0
                val newPrice = when {
                    num != null && q.contains("%") -> p.price * (1 + (if (q.contains("bajo")) -num else num) / 100)
                    num != null -> num
                    q.contains("bajo") -> p.price * 0.9
                    else -> p.price * 1.1
                }
                return simulatePrice(p, sold, newPrice)
            }
            if (q.contains("precio") || q.contains("simula")) return "Dime el producto y el nuevo precio. Ejemplo: \"¿Qué pasa si subo Refresco 600ml a 20?\" o usa el botón Simular precio."
        }
        val totalSales = ctx.sales.sumOf { it.total }
        val profit = ctx.sales.sumOf { it.profit }
        val expenses = ctx.movements.filter { it.type == MovementType.EXPENSE }.sumOf { it.amount }
        return when {
            q.contains("fuga") || q.contains("perd") || q.contains("pierdo") -> {
                val a = report.alerts.filter { it.alertLevel == AlertLevel.CRITICAL || it.title.contains("Gasto") || it.title.contains("estancados") }
                if (a.isEmpty()) "No detecto fugas de dinero en los últimos 30 días. Utilidad neta: ${Money.f(profit - expenses)}."
                else "Posibles fugas detectadas:\n\n" + a.joinToString("\n\n") { "• ${it.title}: ${it.message}" }
            }
            q.contains("surt") || q.contains("reabast") || q.contains("stock") || q.contains("compr") || q.contains("invent") -> {
                val low = products.filter { it.stock <= it.minStock }
                if (low.isEmpty()) "Todo tu inventario está por encima del mínimo."
                else "Debes surtir:\n\n" + low.joinToString("\n") { "• ${it.name}: ${it.stock} pzas (mínimo ${it.minStock})" }
            }
            q.contains("vende poco") || q.contains("estanc") || q.contains("menos") || q.contains("no se vende") -> {
                val sorted = ctx.products.sortedBy { it.sold_30d }.take(5)
                "Productos con menor venta (30 días):\n\n" + sorted.joinToString("\n") { "• ${it.name}: ${it.sold_30d} pzas" }
            }
            q.contains("mas vend") || q.contains("mejor") || q.contains("estrella") || q.contains("top") -> {
                val sorted = ctx.products.sortedByDescending { it.sold_30d }.take(5)
                "Productos más vendidos (30 días):\n\n" + sorted.joinToString("\n") { "• ${it.name}: ${it.sold_30d} pzas" }
            }
            q.contains("proyec") || q.contains("pronost") || q.contains("futuro") || q.contains("mes que viene") ->
                "Proyección para los próximos 30 días: ${Money.f(report.projection30Days)} en ventas, basada en la tendencia de tus ventas diarias."
            q.contains("gan") || q.contains("utilidad") -> "Últimos 30 días:\n• Ventas: ${Money.f(totalSales)}\n• Ganancia bruta: ${Money.f(profit)}\n• Gastos: ${Money.f(expenses)}\n• Utilidad neta: ${Money.f(profit - expenses)}"
            q.contains("caja") || q.contains("efectivo") || q.contains("dinero") -> "Dinero actual en caja: ${Money.f(ctx.cash)}."
            q.contains("gasto") -> {
                val by = ctx.movements.filter { it.type == MovementType.EXPENSE }.groupBy { it.category }.mapValues { e -> e.value.sumOf { it.amount } }
                if (by.isEmpty()) "No hay gastos registrados en los últimos 30 días."
                else "Gastos (30 días): ${Money.f(expenses)}\n\n" + by.entries.sortedByDescending { it.value }.joinToString("\n") { "• ${it.key}: ${Money.f(it.value)}" }
            }
            q.contains("venta") || q.contains("vendi") -> "Ventas últimos 30 días: ${Money.f(totalSales)} en ${ctx.sales.size} tickets. Ticket promedio: ${Money.f(if (ctx.sales.isEmpty()) 0.0 else totalSales / ctx.sales.size)}."
            q.contains("hola") || q.contains("ayuda") || q.contains("que puedes") ->
                "¡Hola! Soy el Asistente IA de Vortex ERP. Puedo:\n• Detectar fugas de dinero\n• Decirte qué surtir\n• Mostrar qué se vende poco o más\n• Proyectar tus ventas\n• Simular precios: \"¿Qué pasa si subo Papas Sabritas a 25?\""
            else -> "${report.summary}\n\nPregúntame por: fugas, surtir, productos estancados, más vendidos, proyección, ganancias, gastos o simulación de precios."
        }
    }
}
