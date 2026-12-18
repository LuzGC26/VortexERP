package com.vortex.erp.ai

enum class AlertLevel { CRITICAL, WARNING, INFO, SUCCESS }

data class AiAlert(
    val level: String,
    val title: String,
    val message: String
) {
    val alertLevel: AlertLevel get() = runCatching { AlertLevel.valueOf(level.uppercase()) }.getOrDefault(AlertLevel.INFO)
}

data class AiReport(
    val summary: String,
    val alerts: List<AiAlert>,
    val projection30Days: Double,
    val source: String
)

// ----- DTOs Retrofit (API Flask) -----
data class ProductDto(val id: Long, val name: String, val price: Double, val cost: Double, val stock: Int, val min_stock: Int, val sold_30d: Int)
data class SaleDto(val timestamp: Long, val total: Double, val profit: Double)
data class MovementDto(val timestamp: Long, val type: String, val category: String, val amount: Double)
data class AnalyzeRequest(val business: String, val cash: Double, val products: List<ProductDto>, val sales: List<SaleDto>, val movements: List<MovementDto>)
data class AnalyzeResponse(val summary: String?, val alerts: List<AiAlert>?, val projection_30d: Double?)
data class ChatRequest(val question: String, val context: AnalyzeRequest)
data class ChatResponse(val answer: String?)
