"""
Vortex ERP - API REST de Inteligencia Artificial (Python + Flask).
Consumida por la app Android mediante Retrofit.

Ejecutar:
    pip install -r requirements.txt
    python app.py
Luego en la app: Configuración > URL del servidor IA > http://IP_DE_TU_PC:5000
"""
from datetime import datetime, timedelta
from collections import defaultdict
from flask import Flask, jsonify, request

app = Flask(__name__)


def money(v):
    return f"${v:,.2f}"


def project_30(sales):
    if not sales:
        return 0.0
    start = datetime.now().replace(hour=0, minute=0, second=0, microsecond=0) - timedelta(days=29)
    daily = [0.0] * 30
    for s in sales:
        idx = (datetime.fromtimestamp(s["timestamp"] / 1000) - start).days
        if 0 <= idx < 30:
            daily[idx] += s["total"]
    first = next((i for i, v in enumerate(daily) if v > 0), 0)
    ys = daily[first:]
    n = len(ys)
    if n < 3:
        return sum(ys) / max(n, 1) * 30
    xm, ym = (n - 1) / 2, sum(ys) / n
    num = sum((i - xm) * (y - ym) for i, y in enumerate(ys))
    den = sum((i - xm) ** 2 for i in range(n))
    slope = num / den if den else 0
    return sum(max(0.0, ym + slope * (k - xm)) for k in range(n, n + 30))


def analyze_data(d):
    alerts = []
    sales, movs, products = d.get("sales", []), d.get("movements", []), d.get("products", [])
    income = sum(s["total"] for s in sales)
    profit = sum(s["profit"] for s in sales)
    expenses = sum(m["amount"] for m in movs if m["type"] == "GASTO")

    if expenses > profit and expenses > 0:
        alerts.append({"level": "CRITICAL", "title": "Fuga de capital detectada",
                       "message": f"Gastos {money(expenses)} superan la ganancia bruta {money(profit)}."})
    by_cat = defaultdict(float)
    for m in movs:
        if m["type"] == "GASTO":
            by_cat[m["category"]] += m["amount"]
    if by_cat and expenses > 0:
        cat, v = max(by_cat.items(), key=lambda x: x[1])
        if v / expenses > 0.45 and len(by_cat) > 1:
            alerts.append({"level": "WARNING", "title": f"Gasto dominante: {cat}",
                           "message": f"Representa {v / expenses * 100:.0f}% de tus gastos."})
    for p in products:
        if p["stock"] <= 0:
            alerts.append({"level": "CRITICAL", "title": f"Agotado: {p['name']}", "message": "Sin existencias."})
        elif p["stock"] <= p["min_stock"]:
            per_day = p["sold_30d"] / 30
            suggest = max(p["min_stock"] * 2, round(per_day * 14)) - p["stock"]
            alerts.append({"level": "WARNING", "title": f"Surtir: {p['name']}",
                           "message": f"Quedan {p['stock']} pzas. Sugerencia: comprar {max(suggest, 1)}."})
        if p["price"] < p["cost"]:
            alerts.append({"level": "CRITICAL", "title": f"Vendes con pérdida: {p['name']}",
                           "message": "El precio es menor al costo."})
    stagnant = [p for p in products if p["sold_30d"] == 0 and p["stock"] > 0]
    if stagnant and sales:
        alerts.append({"level": "WARNING", "title": f"Productos estancados ({len(stagnant)})",
                       "message": ", ".join(p["name"] for p in stagnant[:5]) + " sin ventas en 30 días."})
    if products:
        top = max(products, key=lambda p: p["sold_30d"])
        if top["sold_30d"] > 0:
            alerts.append({"level": "SUCCESS", "title": f"Producto estrella: {top['name']}",
                           "message": f"{top['sold_30d']} piezas vendidas en 30 días."})
    proj = project_30(sales)
    alerts.append({"level": "INFO", "title": "Proyección de ventas",
                   "message": f"Se proyectan {money(proj)} en los próximos 30 días."})
    order = {"CRITICAL": 0, "WARNING": 1, "SUCCESS": 2, "INFO": 3}
    alerts.sort(key=lambda a: order.get(a["level"], 9))
    summary = (f"Últimos 30 días: ventas {money(income)}, ganancia bruta {money(profit)}, "
               f"gastos {money(expenses)}. Utilidad neta {money(profit - expenses)}.")
    return {"summary": summary, "alerts": alerts, "projection_30d": proj}


@app.get("/health")
def health():
    return jsonify({"status": "ok", "service": "vortex-erp-ai"})


@app.post("/analyze")
def analyze():
    return jsonify(analyze_data(request.get_json(force=True)))


@app.post("/chat")
def chat():
    body = request.get_json(force=True)
    q = body.get("question", "").lower()
    ctx = body.get("context", {})
    r = analyze_data(ctx)
    if "surt" in q or "stock" in q:
        low = [p for p in ctx.get("products", []) if p["stock"] <= p["min_stock"]]
        ans = "Debes surtir:\n" + "\n".join(f"• {p['name']}: {p['stock']} pzas" for p in low) if low else "Inventario en niveles sanos."
    elif "fuga" in q or "pierdo" in q or "perd" in q:
        crit = [a for a in r["alerts"] if a["level"] in ("CRITICAL", "WARNING")]
        ans = "\n".join(f"• {a['title']}: {a['message']}" for a in crit) or "No detecto fugas de dinero."
    elif "proyec" in q:
        ans = f"Proyección 30 días: {money(r['projection_30d'])}"
    else:
        ans = r["summary"]
    return jsonify({"answer": ans})


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000)
