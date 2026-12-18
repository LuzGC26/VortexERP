/* Pantallas de Vortex ERP. Cada vista recibe el contenedor <main> y pinta su HTML5. */
(function () {
  'use strict';
  const { $, $$, esc, money, dateTime, date, iso, folio, num, stockStatus, stockLabel,
          toast, api, dialog, confirmDialog, dialogError, barChart, donutChart, PASTELS } = UI;

  const EXPENSE_CATEGORIES = ['Sueldos', 'Comisiones', 'Proveedores', 'Renta', 'Servicios', 'Deudas', 'Pagos pendientes', 'Transporte', 'Mantenimiento', 'Impuestos', 'Otros gastos'];
  const INCOME_CATEGORIES = ['Aportación de capital', 'Cobro de deuda', 'Préstamo recibido', 'Servicios', 'Otros ingresos'];
  const STAFF_CATEGORIES = ['Sueldos', 'Comisiones'];

  const ICON_SEARCH = '<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7"/><path d="M20 20l-4-4"/></svg>';
  const ICON_PLUS = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 5v14M5 12h14"/></svg>';

  const timeEl = ts => `<time datetime="${iso(ts)}">${esc(dateTime(ts))}</time>`;

  // Estado del punto de venta: se conserva al cambiar de pestaña.
  const pos = { cart: [], query: '' };

  // =========================== DASHBOARD ===========================
  const greeting = () => {
    const h = new Date().getHours();
    return h >= 5 && h < 12 ? 'Buenos días' : h >= 12 && h < 19 ? 'Buenas tardes' : 'Buenas noches';
  };
  const todayLabel = () => {
    const t = new Intl.DateTimeFormat('es-MX', { weekday: 'long', day: 'numeric', month: 'long' }).format(new Date());
    return t.charAt(0).toUpperCase() + t.slice(1);
  };
  const ICONS = {
    cart: '<svg viewBox="0 0 24 24"><path d="M3 4h2l2.4 11h11L21 7H7"/><circle cx="9" cy="20" r="1.2"/><circle cx="18" cy="20" r="1.2"/></svg>',
    wallet: '<svg viewBox="0 0 24 24"><rect x="3" y="6" width="18" height="13" rx="2"/><path d="M3 10h18M7 15h4"/></svg>',
    cash: '<svg viewBox="0 0 24 24"><path d="M4 7h16v10H4z"/><circle cx="12" cy="12" r="2.5"/><path d="M7 7V5h10v2"/></svg>',
    receipt: '<svg viewBox="0 0 24 24"><path d="M6 3h12v18l-3-2-3 2-3-2-3 2z"/><path d="M9 8h6M9 12h6"/></svg>',
    box: '<svg viewBox="0 0 24 24"><path d="M3 7l9-4 9 4-9 4zM3 7v10l9 4 9-4V7M12 11v10"/></svg>',
    team: '<svg viewBox="0 0 24 24"><circle cx="9" cy="8" r="3.2"/><path d="M3 20c.6-3.4 3-5 6-5s5.4 1.6 6 5"/><circle cx="17" cy="9" r="2.4"/><path d="M16 14.2c2.6.2 4.4 1.8 5 4.8"/></svg>'
  };
  const shortcut = (href, icon, label) => `<a href="${href}"><span class="sc-icon">${ICONS[icon]}</span>${label}</a>`;

  function lowStockCard(lowStock) {
    return `<section class="card" aria-labelledby="h-low">
        <div class="card-head"><h3 id="h-low">Por surtir</h3><a class="small" href="#/inventario">Ver inventario</a></div>
        ${lowStock.length ? '<ul class="stock-list">' + lowStock.map(p => {
          const pct = Math.max(0, Math.min(100, Math.round(p.stock / Math.max(p.minStock * 2, 1) * 100)));
          return `<li><div class="row-between"><span>${esc(p.name)}</span><span class="small ${p.stock <= 0 ? 'c-red' : 'muted'}">${p.stock <= 0 ? 'Agotado' : 'Quedan ' + p.stock + ' · mín. ' + p.minStock}</span></div>
           <meter min="0" max="100" low="34" high="67" optimum="100" value="${pct}" aria-label="Nivel de existencias de ${esc(p.name)}"></meter></li>`;
        }).join('') + '</ul>'
          : '<p class="muted">Todo el inventario está en niveles adecuados.</p>'}
      </section>`;
  }

  /** Inicio de un trabajador: solo sus ventas del día, accesos y existencias. Sin finanzas. */
  function workerDashboard(el, r) {
    const d = r.data;
    el.innerHTML = `
      <section class="hero" aria-labelledby="h-hero">
        <p class="hero-date">${esc(todayLabel())}</p>
        <h2 class="hero-greet" id="h-hero">${esc(greeting())}, ${esc(r.user || '')}</h2>
        <div class="hero-main">
          <span class="hero-label">Tus ventas de hoy</span>
          <strong class="hero-amount">${money(d.mySalesToday)}</strong>
          <span class="hero-sub">${d.myTicketsToday} ${d.myTicketsToday === 1 ? 'venta' : 'ventas'} · ${d.ticketsToday} en todo el negocio</span>
        </div>
      </section>
      <nav class="shortcuts" aria-label="Accesos rápidos">
        ${shortcut('#/vender', 'cart', 'Vender')}${shortcut('#/inventario', 'box', 'Inventario')}${shortcut('#/cortes', 'cash', 'Corte')}${shortcut('#/tickets', 'receipt', 'Tickets')}
      </nav>
      ${lowStockCard(d.lowStock)}`;
  }

  async function dashboard(el) {
    const r = await api('dashboard.get');
    if (r.role !== 'ADMIN') { workerDashboard(el, r); return; }
    const d = r.data;
    const greet = greeting();
    const totalExp = d.expensesByCategory.reduce((a, c) => a + c.total, 0);
    const alert = r.alert;
    const alertLabel = alert ? ({ CRITICAL: ['Urgente', 'badge-red'], WARNING: ['Atención', 'badge-warn'] }[(alert.level || '').toUpperCase()] || ['Aviso', 'badge-blue']) : ['Todo en orden', 'badge-green'];
    el.innerHTML = `
      <section class="hero" aria-labelledby="h-hero">
        <p class="hero-date">${esc(todayLabel())}</p>
        <h2 class="hero-greet" id="h-hero">${esc(greet)}, ${esc(r.user || '')}</h2>
        <div class="hero-main">
          <span class="hero-label">Vendido hoy</span>
          <strong class="hero-amount">${money(d.salesToday)}</strong>
          <span class="hero-sub">${d.ticketsToday} ${d.ticketsToday === 1 ? 'venta registrada' : 'ventas registradas'}</span>
        </div>
        <dl class="hero-stats">
          <div><dt>Ganancia</dt><dd class="${d.netProfitToday < 0 ? 'neg' : ''}">${money(d.netProfitToday)}</dd></div>
          <div><dt>En caja</dt><dd>${money(d.cash)}</dd></div>
          <div><dt>Gastos</dt><dd>${money(d.expensesToday)}</dd></div>
        </dl>
      </section>

      <nav class="shortcuts" aria-label="Accesos rápidos">
        ${shortcut('#/vender', 'cart', 'Vender')}${shortcut('#/finanzas?nuevo=1', 'wallet', 'Gasto')}${shortcut('#/cortes', 'cash', 'Corte')}${shortcut('#/usuarios', 'team', 'Equipo')}
      </nav>
      <div id="first-steps"></div>

      <a class="assistant" href="#/ia" id="ai-banner">
        <span class="assistant-icon" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M12 3v3M12 18v3M3 12h3M18 12h3M6 6l2 2M16 16l2 2M6 18l2-2M16 8l2-2"/><circle cx="12" cy="12" r="3"/></svg></span>
        <span class="grow">
          <span class="row"><strong>Asistente</strong><span class="badge ${alertLabel[1]}">${alertLabel[0]}</span></span>
          <span class="assistant-text">${alert ? esc(alert.title) + '. ' + esc(alert.message) : 'No hay alertas pendientes. Tu negocio va bien.'}</span>
        </span>
        <svg class="chev" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 6l6 6-6 6"/></svg>
      </a>

      <div class="grid-charts">
        <section class="card" aria-labelledby="h-week">
          <div class="card-head"><h3 id="h-week">Ventas de la semana</h3><span class="muted small">Mes: ${money(d.salesMonth)}</span></div>
          <canvas id="bar" role="img" aria-label="Gráfica de barras de ventas por día"></canvas>
        </section>

        <section class="card" aria-labelledby="h-exp">
          <div class="card-head"><h3 id="h-exp">Gastos del mes</h3><a class="small" href="#/finanzas">Ver detalle</a></div>
          <div class="donut-wrap">
            <canvas id="donut" role="img" aria-label="Gráfica de gastos por categoría"></canvas>
            <ul class="legend">${d.expensesByCategory.length ? d.expensesByCategory.slice(0, 6).map((c, i) =>
              `<li><i class="legend-dot" data-color="${i % PASTELS.length}"></i><span class="grow">${esc(c.category)}</span><span class="num">${money(c.total)}</span></li>`).join('')
              : '<li class="muted">Aún no registras gastos este mes.</li>'}</ul>
          </div>
        </section>
      </div>

      ${lowStockCard(d.lowStock)}`;

    $$('.legend-dot', el).forEach(i => { i.style.background = PASTELS[+i.dataset.color]; });
    firstSteps($('#first-steps', el));
    // Las gráficas se dibujan cuando la vista ya está en pantalla (necesitan su ancho real).
    requestAnimationFrame(() => {
      barChart($('#bar', el), d.last7Days.map(x => x.day), d.last7Days.map(x => x.total));
      donutChart($('#donut', el), d.expensesByCategory.map(c => c.total), totalExp > 0 ? money(totalExp) : '');
    });
  }

  /** Guía para un negocio recién creado: desaparece cuando ya hay productos y equipo. */
  async function firstSteps(box) {
    const [products, users] = await Promise.all([api('products.list', {}, { silent: true }), api('users.list', {}, { silent: true })]).catch(() => [[1], [1, 1]]);
    const steps = [];
    if (!products.length) steps.push(['#/producto/nuevo', 'Agrega tus productos', 'Nombre, precio, costo y existencias para poder vender.']);
    if (users.length < 2) steps.push(['#/usuarios', 'Registra a tus trabajadores', 'Cada uno entra con su usuario y PIN, sin ver tus finanzas.']);
    if (!steps.length || !document.body.contains(box)) return;
    box.innerHTML = `<section class="card" aria-labelledby="h-start">
        <div class="card-head"><h3 id="h-start">Primeros pasos</h3></div>
        <ul class="list">${steps.map(([href, t, d]) => `<li><a class="item" href="${href}">
          <span class="grow"><span class="title">${t}</span><br><span class="meta">${d}</span></span>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 6l6 6-6 6"/></svg></a></li>`).join('')}</ul>
      </section>`;
  }

  // =========================== PUNTO DE VENTA ===========================
  async function vender(el) {
    let products = await api('products.list');
    el.innerHTML = `
      <div class="pos">
        <section class="card stack" aria-labelledby="pos-p">
          <h2 id="pos-p">Productos</h2>
          <div class="row">
            <div class="search grow">${ICON_SEARCH}<input id="pos-search" type="search" placeholder="Buscar producto" aria-label="Buscar producto" value="${esc(pos.query)}"></div>
            <button class="btn" type="button" id="btn-scan" aria-label="Escanear código de barras">Código</button>
          </div>
          <ul class="list pos-products" id="pos-products"></ul>
        </section>
        <section class="card stack" aria-labelledby="pos-t">
          <div class="row-between"><h2 id="pos-t">Ticket actual</h2><span class="muted" id="pos-items"></span></div>
          <ul id="cart"></ul>
          <div class="row-between"><span class="muted">Total</span><output id="pos-total" class="total"></output></div>
          <div class="grid-2">
            <button class="btn btn-danger" type="button" id="btn-cancel">Cancelar</button>
            <button class="btn btn-green" type="button" id="btn-charge">Cobrar</button>
          </div>
        </section>
      </div>`;

    const findProduct = id => products.find(p => p.id === id);
    // Mantener el carrito sincronizado con el inventario actual
    pos.cart = pos.cart.filter(c => findProduct(c.id)).map(c => ({ ...c, product: findProduct(c.id) }));

    function renderProducts() {
      const q = pos.query.trim().toLowerCase();
      const list = q ? products.filter(p => p.name.toLowerCase().includes(q) || p.barcode.includes(q) || p.category.toLowerCase().includes(q)) : products;
      $('#pos-products', el).innerHTML = list.length ? list.map(p => {
        const st = stockStatus(p);
        return `<li><button type="button" class="item ${p.stock <= 0 ? 'disabled' : ''}" data-id="${p.id}">
          <span class="dot ${st}" aria-hidden="true"></span>
          <span class="grow"><span class="title">${esc(p.name)}</span><br><span class="meta">${p.stock > 0 ? 'Stock: ' + p.stock + ' · ' + esc(p.category) : 'AGOTADO'}</span></span>
          <span class="amount c-primary">${money(p.price)}</span></button></li>`;
      }).join('') : `<li class="empty">${products.length ? 'Sin resultados' : 'Aún no hay productos. Agrégalos en <a href="#/inventario">Inventario</a>.'}</li>`;
    }

    function renderCart() {
      const total = pos.cart.reduce((a, c) => a + c.product.price * c.qty, 0);
      const count = pos.cart.reduce((a, c) => a + c.qty, 0);
      $('#cart', el).innerHTML = pos.cart.length ? pos.cart.map(c => `
        <li class="cart-item">
          <span><strong>${esc(c.product.name)}</strong><br><span class="muted small">${money(c.product.price)} c/u</span></span>
          <span class="qty">
            <button type="button" data-delta="-1" data-id="${c.id}" aria-label="Quitar uno">−</button>
            <output>${c.qty}</output>
            <button type="button" data-delta="1" data-id="${c.id}" aria-label="Agregar uno">+</button>
          </span>
          <span class="muted small">Subtotal</span><strong class="c-green">${money(c.product.price * c.qty)}</strong>
        </li>`).join('') : '<li class="empty">Toca un producto para agregarlo al ticket</li>';
      $('#pos-total', el).textContent = money(total);
      $('#pos-items', el).textContent = count + ' artículos';
      $('#btn-charge', el).disabled = pos.cart.length === 0;
      return total;
    }

    function add(p) {
      if (p.stock <= 0) { toast(p.name + ' está agotado', true); return; }
      const line = pos.cart.find(c => c.id === p.id);
      const inCart = line ? line.qty : 0;
      if (inCart + 1 > p.stock) { toast(`Stock insuficiente de ${p.name} (disponible: ${p.stock})`, true); return; }
      if (line) line.qty++; else pos.cart.push({ id: p.id, qty: 1, product: p });
      renderCart();
    }

    function delta(id, d) {
      const line = pos.cart.find(c => c.id === id);
      if (!line) return;
      const n = line.qty + d;
      if (n <= 0) pos.cart = pos.cart.filter(c => c.id !== id);
      else if (n > line.product.stock) { toast(`Solo hay ${line.product.stock} pzas de ${line.product.name}`, true); return; }
      else line.qty = n;
      renderCart();
    }

    $('#pos-search', el).addEventListener('input', e => { pos.query = e.target.value; renderProducts(); });
    $('#pos-products', el).addEventListener('click', e => {
      const b = e.target.closest('[data-id]');
      if (b) add(findProduct(+b.dataset.id));
    });
    $('#cart', el).addEventListener('click', e => {
      const b = e.target.closest('[data-delta]');
      if (b) delta(+b.dataset.id, +b.dataset.delta);
    });
    $('#btn-cancel', el).addEventListener('click', async () => {
      if (!pos.cart.length) return;
      if (await confirmDialog('Cancelar venta', '¿Vaciar el ticket actual?', 'Vaciar', true)) { pos.cart = []; renderCart(); }
    });
    $('#btn-scan', el).addEventListener('click', () => {
      dialog({
        title: 'Escanear producto',
        body: `<p class="muted">Escanea o escribe el código de barras del producto.</p>
               <label>Código de barras<input name="code" type="text" inputmode="numeric" pattern="[0-9]*" autocomplete="off" required></label>`,
        actions: [
          { label: 'Cancelar' },
          { label: 'Agregar', cls: 'btn-primary', onClick: async f => {
              const code = f.code.value.trim();
              if (!code) throw new Error('Escribe un código');
              const p = await Vortex.call('products.byBarcode', { code });
              const fresh = findProduct(p.id) || p;
              add(fresh);
              toast(fresh.name + ' agregado');
            } }
        ]
      });
    });
    $('#btn-charge', el).addEventListener('click', () => checkout());

    function checkout() {
      const total = pos.cart.reduce((a, c) => a + c.product.price * c.qty, 0);
      if (total <= 0) return;
      dialog({
        title: 'Cobrar venta',
        body: `<p class="center">Total a cobrar<br><strong class="total">${money(total)}</strong></p>
          <fieldset><legend>Método de pago</legend><div class="chips">
            <label class="chip"><input type="radio" name="method" value="Efectivo" checked><span>Efectivo</span></label>
            <label class="chip"><input type="radio" name="method" value="Tarjeta"><span>Tarjeta</span></label>
            <label class="chip"><input type="radio" name="method" value="Transferencia"><span>Transferencia</span></label>
          </div></fieldset>
          <label id="lbl-received">Efectivo recibido<input name="received" type="number" inputmode="decimal" min="0" step="0.01" placeholder="${total.toFixed(2)}"></label>
          <output id="change" class="c-green"></output>`,
        onOpen: body => {
          const f = $('#dialog-form');
          const upd = () => {
            const m = f.method.value;
            $('#lbl-received', body).hidden = m !== 'Efectivo';
            const rec = num(f.received.value);
            const out = $('#change', body);
            if (m !== 'Efectivo' || isNaN(rec)) { out.textContent = ''; return; }
            out.className = rec >= total ? 'c-green' : 'c-red';
            out.textContent = rec >= total ? 'Cambio: ' + money(rec - total) : 'Faltan: ' + money(total - rec);
          };
          f.addEventListener('input', upd);
          f.addEventListener('change', upd);
        },
        actions: [
          { label: 'Cancelar' },
          { label: 'Finalizar venta', cls: 'btn-green', onClick: async f => {
              const method = f.method.value;
              let received = num(f.received.value);
              if (method === 'Efectivo') {
                if (isNaN(received)) received = total;
                if (received < total) throw new Error('Monto insuficiente');
              } else received = total;
              const r = await Vortex.call('pos.checkout', {
                items: pos.cart.map(c => ({ id: c.id, qty: c.qty })), method, received
              });
              pos.cart = []; pos.query = '';
              setTimeout(() => success(r), 0);
            } }
        ]
      });
    }

    async function success(r) {
      products = await api('products.list');
      $('#pos-search', el).value = '';
      renderProducts(); renderCart();
      const v = await dialog({
        title: '¡Venta exitosa!',
        body: `<p class="pre">Ticket ${folio(r.saleId)}
Total: ${money(r.total)} (${esc(r.method)})${r.method === 'Efectivo' ? '\nCambio: ' + money(r.change) : ''}

<span class="c-green">Inventario actualizado
Movimiento registrado en caja
Ganancias recalculadas</span></p>`,
        actions: [{ label: 'Ver ticket', value: 'ticket' }, { label: 'Siguiente cliente', value: 'next', cls: 'btn-primary' }]
      });
      if (v === 'ticket') location.hash = '#/ticket/' + r.saleId;
    }

    renderProducts();
    renderCart();
  }

  // =========================== INVENTARIO ===========================
  async function inventario(el) {
    const products = await api('products.list');
    const value = products.reduce((a, p) => a + p.cost * p.stock, 0);
    const low = products.filter(p => p.stock <= p.minStock).length;
    const pieces = products.reduce((a, p) => a + p.stock, 0);
    el.innerHTML = `
      <p class="muted small">${products.length} productos · ${pieces} pzas · Valor ${money(value)} · ${low} por surtir</p>
      <div class="search">${ICON_SEARCH}<input id="inv-search" type="search" placeholder="Buscar producto" aria-label="Buscar producto"></div>
      <fieldset><legend class="sr-only">Filtro</legend><div class="chips" id="inv-filter">
        <label class="chip"><input type="radio" name="f" value="all" checked><span>Todos</span></label>
        <label class="chip"><input type="radio" name="f" value="low"><span>Stock bajo</span></label>
        <label class="chip"><input type="radio" name="f" value="out"><span>Agotados</span></label>
      </div></fieldset>
      <ul class="list" id="inv-list"></ul>
      <a class="fab" href="#/producto/nuevo" aria-label="Agregar producto">${ICON_PLUS}</a>`;

    const render = () => {
      const q = $('#inv-search', el).value.trim().toLowerCase();
      const f = $('input[name=f]:checked', el).value;
      const list = products.filter(p =>
        (!q || p.name.toLowerCase().includes(q) || p.barcode.includes(q) || p.category.toLowerCase().includes(q)) &&
        (f === 'low' ? p.stock >= 1 && p.stock <= p.minStock : f === 'out' ? p.stock <= 0 : true));
      $('#inv-list', el).innerHTML = list.length ? list.map(p => {
        const st = stockStatus(p);
        const cls = st === 'ok' ? 'c-green' : st === 'medium' ? 'c-warn' : 'c-red';
        return `<li><a class="item ${p.stock <= p.minStock ? 'low' : ''}" href="#/producto/${p.id}">
          <span class="dot ${st}" aria-hidden="true"></span>
          <span class="grow"><span class="title">${esc(p.name)}</span><br>
            <span class="meta">${esc(p.category)}${p.barcode ? ' · ' + esc(p.barcode) : ''} · Costo ${money(p.cost)}</span></span>
          <span class="center"><strong class="c-primary">${money(p.price)}</strong><br><span class="small ${cls}">${p.stock <= 0 ? 'AGOTADO' : p.stock + ' pzas'}</span></span>
        </a></li>`;
      }).join('') : `<li class="empty">${products.length ? 'No hay productos que coincidan' : 'Tu inventario está vacío. Toca + para agregar tu primer producto.'}</li>`;
    };
    $('#inv-search', el).addEventListener('input', render);
    $('#inv-filter', el).addEventListener('change', render);
    render();
  }

  // =========================== DETALLE DE PRODUCTO ===========================
  async function producto(el, param) {
    const isNew = param === 'nuevo';
    let p = { id: 0, name: '', barcode: '', category: 'General', price: '', cost: '', stock: '', minStock: 5 };
    let sold30 = 0;
    const isAdmin = App.session && App.session.isAdmin;
    let canDelete = isAdmin, canPay = isAdmin;
    if (!isNew) {
      const r = await api('products.get', { id: +param });
      p = r.product; sold30 = r.sold30; canDelete = r.canDelete; canPay = r.canPay;
    }
    App.setTitle(isNew ? 'Nuevo producto' : 'Detalles de producto');
    const st = isNew ? null : stockStatus(p);
    el.innerHTML = `
      ${isNew ? '' : `<article class="card ${st === 'ok' ? 'alert-success' : st === 'medium' ? 'alert-warning' : 'alert-critical'}">
        <h2 class="${st === 'ok' ? 'c-green' : st === 'medium' ? 'c-warn' : 'c-red'}">${stockLabel[st]}</h2>
        <meter min="0" max="${Math.max(p.minStock * 3, 1)}" low="${p.minStock}" high="${p.minStock * 2}" optimum="${p.minStock * 3}" value="${Math.max(p.stock, 0)}"></meter>
        <p class="muted small pre">Vendidos (30 días): ${sold30} pzas
Valor en inventario: ${money(p.cost * p.stock)}
Última actualización: ${esc(dateTime(p.updatedAt))}</p>
      </article>`}
      <form id="pform" class="card form" novalidate>
        <label>Nombre<input name="name" required maxlength="80" value="${esc(p.name)}"></label>
        <div class="grid-2">
          <label>Código de barras<input name="barcode" inputmode="numeric" maxlength="30" value="${esc(p.barcode)}"></label>
          <label>Categoría<input name="category" list="cats" maxlength="40" value="${esc(p.category)}"></label>
        </div>
        <datalist id="cats"></datalist>
        <div class="grid-2">
          <label>Precio de venta<input name="price" type="number" inputmode="decimal" min="0.01" step="0.01" required value="${p.price}"></label>
          <label>Costo<input name="cost" type="number" inputmode="decimal" min="0" step="0.01" required value="${p.cost}"></label>
        </div>
        <output id="margin" class="small"></output>
        <div class="grid-2">
          <label>Existencias<input name="stock" type="number" inputmode="numeric" min="0" step="1" required value="${p.stock}"></label>
          <label>Stock mínimo<input name="minStock" type="number" inputmode="numeric" min="0" step="1" value="${p.minStock}"></label>
        </div>
        <p class="error" id="perr" role="alert"></p>
        <button class="btn btn-primary" type="submit">Guardar</button>
        ${isNew ? '' : `<div class="${isAdmin ? 'grid-2' : 'stack'}">
          <button class="btn btn-outline" type="button" id="btn-restock">Surtir</button>
          ${isAdmin ? '<button class="btn btn-outline" type="button" id="btn-sim">Simular precio</button>' : ''}
        </div>
        ${canDelete ? '<button class="btn btn-danger" type="button" id="btn-del">Eliminar producto</button>' : ''}`}
      </form>`;

    const f = $('#pform', el);
    // Sugerencias de categoría: solo las que el negocio ya usa (nada precargado).
    api('products.list', {}, { silent: true }).then(list => {
      const cats = [...new Set(list.map(x => x.category).filter(Boolean))].sort();
      $('#cats', el).innerHTML = cats.map(c => `<option value="${esc(c)}">`).join('');
    }).catch(() => {});
    const updMargin = () => {
      const price = num(f.price.value), cost = num(f.cost.value);
      const out = $('#margin', el);
      if (!(price > 0) || isNaN(cost)) { out.textContent = ''; return; }
      const m = (price - cost) / price * 100;
      out.className = 'small ' + (m < 0 ? 'c-red' : m < 12 ? 'c-warn' : 'c-green');
      out.textContent = `Ganancia por pieza: ${money(price - cost)} (margen ${m.toFixed(1)}%)`;
    };
    f.addEventListener('input', updMargin);
    updMargin();

    f.addEventListener('submit', async e => {
      e.preventDefault();
      $$('input', f).forEach(i => i.setAttribute('aria-invalid', String(!i.checkValidity())));
      if (!f.checkValidity()) { $('#perr', el).textContent = 'Revisa los campos marcados.'; return; }
      $('#perr', el).textContent = '';
      try {
        await api('products.save', {
          id: p.id, name: f.name.value, barcode: f.barcode.value, category: f.category.value,
          price: f.price.value, cost: f.cost.value, stock: f.stock.value, minStock: f.minStock.value || 5
        });
        toast(isNew ? 'Producto agregado' : 'Producto actualizado');
        history.back();
      } catch (_) { /* toast ya mostrado */ }
    });

    if (isNew) return;
    if (canDelete) $('#btn-del', el).addEventListener('click', async () => {
      if (!await confirmDialog('Eliminar producto', `¿Eliminar "${p.name}" del inventario? Esta acción no se puede deshacer.`, 'Eliminar', true)) return;
      await api('products.delete', { id: p.id });
      toast('Producto eliminado');
      history.back();
    });
    $('#btn-restock', el).addEventListener('click', () => dialog({
      title: 'Surtir ' + p.name,
      body: `<label>Cantidad recibida<input name="qty" type="number" inputmode="numeric" min="1" step="1" required></label>
             <label>Costo unitario<input name="ucost" type="number" inputmode="decimal" min="0" step="0.01" value="${p.cost}"></label>
             ${canPay ? '<label class="check"><input type="checkbox" name="pay" checked> Pagar con dinero de caja (registrar gasto)</label>' : '<p class="muted small">El pago al proveedor lo registra el administrador.</p>'}`,
      actions: [
        { label: 'Cancelar' },
        { label: 'Registrar', cls: 'btn-primary', onClick: async fm => {
            const qty = parseInt(fm.qty.value, 10);
            if (!(qty > 0)) throw new Error('Cantidad inválida');
            await Vortex.call('products.restock', { id: p.id, qty, cost: fm.ucost.value, pay: !!(fm.pay && fm.pay.checked) });
            toast(`Inventario actualizado: +${qty} pzas`);
            setTimeout(() => App.refresh(), 0);
          } }
      ]
    }));
    if (isAdmin) $('#btn-sim', el).addEventListener('click', () => simulateDialog(p));
  }

  function simulateDialog(p, onApply) {
    let lastPrice = null;
    return dialog({
      title: '¿Qué pasa si cambio el precio?',
      body: `<label>Nuevo precio (actual ${money(p.price)})<input name="np" type="number" inputmode="decimal" min="0.01" step="0.01" value="${p.price}"></label>
             <output id="sim-out" class="pre card"></output>`,
      onOpen: body => {
        const f = $('#dialog-form');
        let t = null;
        const run = () => {
          clearTimeout(t);
          t = setTimeout(async () => {
            const np = num(f.np.value);
            if (!(np > 0)) { $('#sim-out', body).textContent = ''; return; }
            try {
              const r = await Vortex.call('products.simulate', { id: p.id, price: np });
              lastPrice = np;
              $('#sim-out', body).textContent = r.text;
            } catch (e) { dialogError(e.message); }
          }, 250);
        };
        f.np.addEventListener('input', run);
      },
      actions: [
        { label: 'Cerrar' },
        { label: 'Aplicar precio', cls: 'btn-primary', onClick: async () => {
            if (!(lastPrice > 0)) throw new Error('Escribe un nuevo precio');
            await Vortex.call('products.save', { ...p, price: lastPrice });
            toast('Precio actualizado a ' + money(lastPrice));
            setTimeout(() => (onApply ? onApply() : App.refresh()), 0);
          } }
      ]
    });
  }

  // =========================== ASISTENTE IA ===========================
  const chat = [{ text: '¡Hola! Soy tu Asistente IA de Vortex ERP.\nPregúntame dónde estás perdiendo dinero, qué surtir, qué se vende poco o simula un precio.', user: false }];
  let aiTab = 'analysis';

  async function ia(el) {
    el.innerHTML = `
      <div class="tabs" role="tablist">
        <button type="button" role="tab" id="t-an" aria-controls="p-an" aria-selected="${aiTab === 'analysis'}">Análisis</button>
        <button type="button" role="tab" id="t-ch" aria-controls="p-ch" aria-selected="${aiTab === 'chat'}">Chat</button>
      </div>
      <section id="p-an" role="tabpanel" aria-labelledby="t-an" class="stack" ${aiTab === 'analysis' ? '' : 'hidden'}>
        <article class="card highlight">
          <p class="muted small">Proyección de ventas · próximos 30 días</p>
          <strong class="total c-primary" id="ai-proj">…</strong>
          <p id="ai-sum" class="small"></p>
          <p id="ai-src" class="muted small"></p>
        </article>
        <div class="grid-2">
          <button class="btn btn-outline" type="button" id="ai-sim">Simular precio</button>
          <button class="btn" type="button" id="ai-refresh">Actualizar análisis</button>
        </div>
        <div id="ai-alerts" class="stack" aria-live="polite"></div>
      </section>
      <section id="p-ch" role="tabpanel" aria-labelledby="t-ch" class="stack" ${aiTab === 'chat' ? '' : 'hidden'}>
        <div class="chat" id="chat" aria-live="polite"></div>
        <div class="chips" id="sugs"></div>
        <form class="chat-input" id="chat-form" autocomplete="off">
          <input name="q" type="text" placeholder="Pregúntale a la IA…" aria-label="Pregunta" maxlength="300">
          <button class="btn btn-primary" type="submit">Enviar</button>
        </form>
      </section>`;

    const tabs = { analysis: ['#t-an', '#p-an'], chat: ['#t-ch', '#p-ch'] };
    Object.entries(tabs).forEach(([k, [t]]) => $(t, el).addEventListener('click', () => {
      aiTab = k;
      Object.entries(tabs).forEach(([k2, [t2, p2]]) => {
        $(t2, el).setAttribute('aria-selected', String(k2 === k));
        $(p2, el).hidden = k2 !== k;
      });
      if (k === 'chat') renderChat();
    }));

    async function analyze() {
      const r = await api('ai.analyze');
      $('#ai-proj', el).textContent = money(r.projection30Days);
      $('#ai-sum', el).textContent = r.summary;
      $('#ai-src', el).textContent = 'Fuente: ' + r.source;
      const cls = { CRITICAL: ['alert-critical', 'c-red', 'Urgente'], WARNING: ['alert-warning', 'c-warn', 'Atención'], SUCCESS: ['alert-success', 'c-green', 'Positivo'], INFO: ['alert-info', 'c-primary', 'Información'] };
      $('#ai-alerts', el).innerHTML = r.alerts.map(a => {
        const c = cls[(a.level || 'INFO').toUpperCase()] || cls.INFO;
        return `<article class="card ${c[0]}"><p class="alert-tag ${c[1]}">${c[2]}</p><h3 class="alert-title">${esc(a.title)}</h3><p class="small">${esc(a.message)}</p></article>`;
      }).join('');
    }

    function renderChat() {
      const box = $('#chat', el);
      box.innerHTML = chat.map(m => `<p class="bubble ${m.user ? 'user' : 'ai'} ${m.typing ? 'typing' : ''}">${esc(m.text)}</p>`).join('');
      box.scrollTop = box.scrollHeight;
    }

    async function ask(q) {
      q = (q || '').trim();
      if (!q) return;
      const typing = { text: 'Analizando…', user: false, typing: true };
      chat.push({ text: q, user: true }, typing);
      renderChat();
      let answer;
      try { answer = (await Vortex.call('ai.ask', { question: q })).answer; }
      catch (e) { answer = 'No pude analizar eso: ' + e.message; }
      chat.splice(chat.indexOf(typing), 1, { text: answer, user: false });
      if (document.body.contains(el) && $('#chat', el)) renderChat();
    }

    const sugs = ['¿Dónde pierdo dinero?', '¿Qué debo surtir?', '¿Qué se vende poco?', 'Más vendidos', 'Proyección de ventas', 'Mis ganancias', 'Gastos', '¿Qué pasa si subo un precio?'];
    $('#sugs', el).innerHTML = sugs.map(s => `<button type="button" class="chip-btn">${esc(s)}</button>`).join('');
    $('#sugs', el).addEventListener('click', e => {
      const b = e.target.closest('button');
      if (!b) return;
      if (b.textContent.startsWith('¿Qué pasa')) productSimulator(); else ask(b.textContent);
    });
    $('#chat-form', el).addEventListener('submit', e => {
      e.preventDefault();
      const i = e.target.q; ask(i.value); i.value = '';
    });
    $('#ai-refresh', el).addEventListener('click', analyze);
    $('#ai-sim', el).addEventListener('click', productSimulator);

    async function productSimulator() {
      const products = await api('products.list');
      if (!products.length) { toast('No hay productos', true); return; }
      const v = await dialog({
        title: 'Simulador de precios IA',
        body: `<label>Producto<select name="pid">${products.map(p => `<option value="${p.id}">${esc(p.name)} (${money(p.price)})</option>`).join('')}</select></label>`,
        actions: [{ label: 'Cancelar' }, { label: 'Continuar', value: 'go', cls: 'btn-primary', onClick: f => { productSimulator.pid = +f.pid.value; } }]
      });
      if (v !== 'go') return;
      const p = products.find(x => x.id === productSimulator.pid);
      simulateDialog(p, analyze);
    }

    renderChat();
    await analyze();
  }

  // =========================== FINANZAS ===========================
  const fin = { period: 'month', type: 'all' };

  async function finanzas(el, _p, query) {
    const all = await api('movements.list');
    const now = new Date();
    const startToday = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const startMonth = new Date(now.getFullYear(), now.getMonth(), 1).getTime();
    el.innerHTML = `
      <fieldset><legend>Periodo</legend><div class="chips" id="f-period">
        ${[['today', 'Hoy'], ['month', 'Este mes'], ['all', 'Todo']].map(([v, l]) => `<label class="chip"><input type="radio" name="period" value="${v}" ${fin.period === v ? 'checked' : ''}><span>${l}</span></label>`).join('')}
      </div></fieldset>
      <section class="kpis kpis-3" aria-label="Resumen">
        <article class="card kpi"><span class="label">Ingresos</span><strong class="value c-green" id="f-in"></strong></article>
        <article class="card kpi"><span class="label">Gastos</span><strong class="value c-red" id="f-out"></strong></article>
        <article class="card kpi"><span class="label">Balance</span><strong class="value" id="f-bal"></strong></article>
      </section>
      <fieldset><legend>Tipo</legend><div class="chips" id="f-type">
        ${[['all', 'Todos'], ['income', 'Ingresos'], ['expense', 'Gastos'], ['staff', 'Personal']].map(([v, l]) => `<label class="chip"><input type="radio" name="type" value="${v}" ${fin.type === v ? 'checked' : ''}><span>${l}</span></label>`).join('')}
      </div></fieldset>
      <ul class="list" id="f-list"></ul>
      <button class="fab" type="button" id="f-add" aria-label="Nuevo movimiento">${ICON_PLUS}</button>`;

    const inPeriod = m => fin.period === 'today' ? m.timestamp >= startToday : fin.period === 'month' ? m.timestamp >= startMonth : true;
    const render = () => {
      const per = all.filter(inPeriod);
      const inc = per.filter(m => m.type === 'INGRESO').reduce((a, m) => a + m.amount, 0);
      const exp = per.filter(m => m.type === 'GASTO').reduce((a, m) => a + m.amount, 0);
      $('#f-in', el).textContent = money(inc);
      $('#f-out', el).textContent = money(exp);
      const bal = $('#f-bal', el);
      bal.textContent = money(inc - exp);
      bal.className = 'value ' + (inc - exp >= 0 ? 'c-primary' : 'c-red');
      const list = per.filter(m => fin.type === 'income' ? m.type === 'INGRESO' : fin.type === 'expense' ? m.type === 'GASTO' : fin.type === 'staff' ? STAFF_CATEGORIES.includes(m.category) : true);
      $('#f-list', el).innerHTML = list.length ? list.map(m => {
        const income = m.type === 'INGRESO';
        return `<li><button type="button" class="item" data-id="${m.id}">
          <span class="grow"><span class="title">${esc(m.description || m.category)}</span><br>
          <span class="meta">${esc(m.category)} · ${timeEl(m.timestamp)}${m.saleId ? ' · ticket' : ''}</span></span>
          <span class="amount ${income ? 'c-green' : 'c-red'}">${income ? '+' : '-'}${money(m.amount)}</span></button></li>`;
      }).join('') : '<li class="empty">Sin movimientos en este periodo</li>';
    };
    $('#f-period', el).addEventListener('change', e => { fin.period = e.target.value; render(); });
    $('#f-type', el).addEventListener('change', e => { fin.type = e.target.value; render(); });
    $('#f-list', el).addEventListener('click', e => {
      const b = e.target.closest('[data-id]');
      if (!b) return;
      const m = all.find(x => x.id === +b.dataset.id);
      if (m.saleId) location.hash = '#/ticket/' + m.saleId; else editor(m);
    });
    $('#f-add', el).addEventListener('click', () => editor(null));

    function editor(m) {
      const isExp = m ? m.type === 'GASTO' : true;
      const actions = [{ label: 'Cancelar' }];
      if (m) actions.push({ label: 'Eliminar', cls: 'btn-danger', onClick: async () => {
        await Vortex.call('movements.delete', { id: m.id });
        toast('Movimiento eliminado');
        setTimeout(() => App.refresh(), 0);
      } });
      actions.push({ label: 'Guardar', cls: 'btn-primary', onClick: async f => {
        const amount = num(f.amount.value);
        if (!(amount > 0)) throw new Error('Monto inválido');
        if (!f.category.value.trim()) throw new Error('Elige una categoría');
        await Vortex.call('movements.save', { id: m ? m.id : 0, type: f.mtype.value, category: f.category.value, description: f.description.value, amount });
        toast(f.mtype.value === 'INGRESO' ? 'Ingreso registrado' : 'Gasto registrado');
        setTimeout(() => App.refresh(), 0);
      } });
      dialog({
        title: m ? 'Editar movimiento' : 'Nuevo movimiento',
        body: `<fieldset><legend>Tipo</legend><div class="chips">
            <label class="chip"><input type="radio" name="mtype" value="GASTO" ${isExp ? 'checked' : ''}><span>Gasto</span></label>
            <label class="chip"><input type="radio" name="mtype" value="INGRESO" ${isExp ? '' : 'checked'}><span>Ingreso</span></label>
          </div></fieldset>
          <label>Categoría<input name="category" list="mcats" required maxlength="40" value="${m ? esc(m.category) : ''}" autocomplete="off"></label>
          <datalist id="mcats"></datalist>
          <label>Descripción<input name="description" maxlength="120" value="${m ? esc(m.description) : ''}"></label>
          <label>Monto<input name="amount" type="number" inputmode="decimal" min="0.01" step="0.01" required value="${m ? m.amount : ''}"></label>`,
        onOpen: body => {
          const f = $('#dialog-form');
          const fill = () => {
            const cats = f.mtype.value === 'GASTO' ? EXPENSE_CATEGORIES : INCOME_CATEGORIES;
            $('#mcats', body).innerHTML = cats.map(c => `<option value="${esc(c)}">`).join('');
          };
          f.addEventListener('change', e => { if (e.target.name === 'mtype') { fill(); f.category.value = ''; } });
          fill();
        },
        actions
      });
    }

    render();
    if (query.get('nuevo')) { history.replaceState(null, '', '#/finanzas'); editor(null); }
  }

  // =========================== TICKETS ===========================
  async function tickets(el) {
    const sales = await api('sales.list');
    el.innerHTML = `
      <p class="muted small">${sales.length} tickets · Total ${money(sales.reduce((a, s) => a + s.total, 0))}${App.session.isAdmin ? ' · Ganancia ' + money(sales.reduce((a, s) => a + s.profit, 0)) : ''}</p>
      <ul class="list">${sales.length ? sales.map(s => `<li><a class="item" href="#/ticket/${s.id}">
        <span class="grow"><span class="title">Ticket ${folio(s.id)}</span><br>
        <span class="meta">${timeEl(s.timestamp)} · ${s.itemsCount} art. · ${esc(s.paymentMethod)}${s.seller ? ' · ' + esc(s.seller) : ''}</span></span>
        <span class="amount c-green">${money(s.total)}</span></a></li>`).join('') : '<li class="empty">Aún no hay ventas registradas</li>'}</ul>`;
  }

  async function ticket(el, id) {
    const r = await api('sales.ticket', { id: +id });
    const s = r.sale, W = 32;
    App.setTitle('Ticket ' + folio(s.id));
    const line = (l, rt) => l.slice(0, W - rt.length - 1).padEnd(W - rt.length) + rt;
    const center = t => t.padStart(Math.floor((W + t.length) / 2)).padEnd(W);
    const sep = '-'.repeat(W);
    const out = [center(r.business.toUpperCase())];
    if (r.address) out.push(center(r.address));
    out.push(center('TICKET DIGITAL'), sep,
      line('Folio:', folio(s.id)), line('Fecha:', dateTime(s.timestamp)), line('Atendió:', s.seller || ''), sep);
    r.items.forEach(it => {
      out.push(it.productName.slice(0, W));
      out.push(line(`  ${it.quantity} x ${money(it.unitPrice)}`, money(it.quantity * it.unitPrice)));
    });
    out.push(sep, line('Artículos:', String(s.itemsCount)), line('TOTAL:', money(s.total)),
      line(`Pago (${s.paymentMethod}):`, money(s.cashReceived)));
    if (s.paymentMethod === 'Efectivo') out.push(line('Cambio:', money(s.change)));
    out.push(sep, center('¡Gracias por su compra!'), center('Generado con Vortex ERP'));
    const text = out.join('\n');
    el.innerHTML = `
      <article class="ticket" aria-label="Ticket ${folio(s.id)}"></article>
      <div class="grid-2">
        <button class="btn btn-outline" type="button" id="t-share">Compartir</button>
        <button class="btn btn-primary" type="button" id="t-done">Listo</button>
      </div>`;
    $('.ticket', el).textContent = text;
    $('#t-share', el).addEventListener('click', () => Vortex.share('Ticket ' + r.business, text));
    $('#t-done', el).addEventListener('click', () => history.back());
  }

  // =========================== CORTE DE CAJA ===========================
  async function cortes(el) {
    const [p, cuts] = await Promise.all([api('cuts.preview'), api('cuts.list')]);
    el.innerHTML = `
      <section class="card">
        <h2>Corte pendiente</h2>
        <dl class="mono small">
          <div class="row-between"><dt>Desde</dt><dd>${p.fromTimestamp ? timeEl(p.fromTimestamp) : 'inicio'}</dd></div>
          <div class="row-between"><dt>Ventas</dt><dd>${p.salesCount} tickets</dd></div>
          <div class="row-between"><dt>Total vendido</dt><dd>${money(p.salesTotal)}</dd></div>
          ${p.profitTotal === undefined ? '' : `<div class="row-between"><dt>Otros ingresos</dt><dd>${money(p.incomeTotal)}</dd></div>
          <div class="row-between"><dt>Gastos</dt><dd>${money(p.expenseTotal)}</dd></div>
          <div class="row-between"><dt>Utilidad</dt><dd>${money(p.profitTotal)}</dd></div>`}
        </dl>
        <p class="c-warn"><strong>Esperado en caja: ${money(p.expectedCash)}</strong></p>
      </section>
      <form class="card form" id="cut-form" novalidate>
        <label>Efectivo contado<input name="counted" type="number" inputmode="decimal" min="0" step="0.01" required></label>
        <output id="cut-diff"></output>
        <button class="btn btn-primary" type="submit">Realizar corte</button>
      </form>
      <h2>Historial de cortes</h2>
      <ul class="list" id="cut-list">${cuts.length ? cuts.map(c => `<li><button type="button" class="item" data-id="${c.id}">
        <span class="grow"><span class="title">Corte ${timeEl(c.timestamp)}</span><br>
        <span class="meta">${c.salesCount} ventas · ${money(c.salesTotal)} · ${esc(c.user)}</span></span>
        <span class="amount ${c.difference >= 0 ? 'c-green' : 'c-red'}">${c.difference >= 0 ? '+' : ''}${money(c.difference)}</span></button></li>`).join('')
        : '<li class="empty">Aún no hay cortes de caja</li>'}</ul>`;

    const f = $('#cut-form', el);
    f.counted.addEventListener('input', () => {
      const c = num(f.counted.value), out = $('#cut-diff', el);
      if (isNaN(c)) { out.textContent = ''; return; }
      const d = c - p.expectedCash;
      out.className = d >= 0 ? 'c-green' : 'c-red';
      out.textContent = Math.abs(d) < 0.005 ? 'Caja cuadrada' : d > 0 ? 'Sobrante: ' + money(d) : 'Faltante: ' + money(-d);
    });
    f.addEventListener('submit', async e => {
      e.preventDefault();
      const c = num(f.counted.value);
      if (isNaN(c) || c < 0) { f.counted.setAttribute('aria-invalid', 'true'); toast('Captura el efectivo contado', true); return; }
      if (!await confirmDialog('Confirmar corte de caja', `Efectivo contado: ${money(c)}\nEsperado: ${money(p.expectedCash)}`, 'Realizar corte')) return;
      const cut = await api('cuts.perform', { counted: c });
      await showCut(cut);
      App.refresh();
    });
    $('#cut-list', el).addEventListener('click', e => {
      const b = e.target.closest('[data-id]');
      if (b) showCut(cuts.find(c => c.id === +b.dataset.id));
    });
  }

  function showCut(c) {
    return dialog({
      title: 'Corte de caja',
      body: `<p class="pre mono small">Fecha: ${esc(dateTime(c.timestamp))}
Realizó: ${esc(c.user)}

Ventas: ${c.salesCount} · ${money(c.salesTotal)}${c.profitTotal === undefined ? '' : `
Otros ingresos: ${money(c.incomeTotal)}
Gastos: ${money(c.expenseTotal)}
Utilidad: ${money(c.profitTotal)}`}

Esperado: ${money(c.expectedCash)}
Contado: ${money(c.countedCash)}
<strong class="${c.difference >= 0 ? 'c-green' : 'c-red'}">Diferencia: ${money(c.difference)}</strong></p>`,
      actions: [{ label: 'OK', cls: 'btn-primary' }]
    });
  }

  // =========================== CONFIGURACIÓN ===========================
  async function configuracion(el) {
    const s = await api('settings.get');
    const status = st => st.firebaseConfigured
      ? 'Estado: conectado' + (st.lastSync > 0 ? ' · Último respaldo ' + dateTime(st.lastSync) : '')
      : 'Estado: sin configurar (la app funciona 100% offline con Room)';
    el.innerHTML = `
      <form class="stack" id="set-form" novalidate autocomplete="off">
        <section class="card form">
          <h2>Negocio</h2>
          <label>Nombre del negocio<input name="business" maxlength="60" value="${esc(s.business)}"></label>
          <label>Dirección (aparece en el ticket)<input name="address" maxlength="80" value="${esc(s.address || '')}"></label>
        </section>
        <section class="card form">
          <h2>Seguridad</h2>
          <p class="muted small">Las contraseñas se guardan cifradas (PBKDF2). Tras 5 intentos fallidos la cuenta se bloquea unos minutos y la sesión se cierra sola después de 30 minutos sin uso.</p>
          <button class="btn" type="button" data-action="change-secret">Cambiar mi contraseña</button>
          <button class="btn" type="button" id="btn-recovery">Generar nuevo código de recuperación</button>
        </section>
        <section class="card form">
          <h2>Servidor IA (Python/Flask)</h2>
          <label>URL del servidor<input name="aiUrl" type="url" placeholder="http://192.168.1.10:5000" value="${esc(s.aiUrl || '')}"></label>
          <p class="muted small">Sin URL o sin conexión se usa el motor IA local (offline).</p>
          <button class="btn" type="button" id="btn-test-ai">Probar conexión</button>
        </section>
        <section class="card form">
          <h2>Firebase (respaldo en la nube)</h2>
          <p class="small ${s.firebaseConfigured ? 'c-green' : 'muted'}" id="fb-status">${esc(status(s))}</p>
          <label>API Key<input name="fbApiKey" value="${esc(s.fbApiKey || '')}" autocapitalize="none"></label>
          <label>App ID<input name="fbAppId" value="${esc(s.fbAppId || '')}" autocapitalize="none"></label>
          <label>Project ID<input name="fbProjectId" value="${esc(s.fbProjectId || '')}" autocapitalize="none"></label>
          <label class="check"><input type="checkbox" name="autoSync" ${s.autoSync ? 'checked' : ''}> Respaldar automáticamente después de cada venta</label>
          <div class="grid-2">
            <button class="btn btn-outline" type="button" id="btn-up">Subir respaldo</button>
            <button class="btn btn-outline" type="button" id="btn-down">Restaurar</button>
          </div>
        </section>
        <button class="btn btn-primary" type="submit">Guardar configuración</button>
        <section class="card form">
          <h2>Datos</h2>
          <p class="muted small">Elimina el negocio de este dispositivo: productos, ventas, finanzas, trabajadores y configuración.</p>
          <button class="btn btn-danger" type="button" id="btn-reset">Borrar todos los datos</button>
        </section>
        <p class="muted small center">Vortex ERP v${esc(s.version)} · HTML5 + Room + Firebase + IA</p>
      </form>`;

    const f = $('#set-form', el);
    const values = () => ({
      business: f.business.value, address: f.address.value, aiUrl: f.aiUrl.value,
      fbApiKey: f.fbApiKey.value, fbAppId: f.fbAppId.value, fbProjectId: f.fbProjectId.value, autoSync: f.autoSync.checked
    });
    const save = async silent => {
      const r = await api('settings.save', values());
      $('#fb-status', el).textContent = status(r);
      App.updateHeader(r.business);
      if (!silent) toast('Configuración guardada');
      return r;
    };
    f.addEventListener('submit', e => { e.preventDefault(); save(false).catch(() => {}); });
    $('#btn-test-ai', el).addEventListener('click', async () => toast(await api('settings.testAi', { url: f.aiUrl.value })));
    $('#btn-up', el).addEventListener('click', async () => {
      try {
        const r = await save(true);
        if (!r.firebaseConfigured) { toast('Captura primero los datos de Firebase', true); return; }
        toast('Subiendo respaldo…');
        const u = await api('sync.upload');
        toast(`Respaldo subido: ${u.count} registros`);
        App.refresh();
      } catch (_) {}
    });
    $('#btn-down', el).addEventListener('click', async () => {
      try {
        const r = await save(true);
        if (!r.firebaseConfigured) { toast('Captura primero los datos de Firebase', true); return; }
        const d = await api('sync.download');
        toast(`Restaurados ${d.count} registros desde la nube`);
      } catch (_) {}
    });
    $('#btn-recovery', el).addEventListener('click', () => dialog({
      title: 'Nuevo código de recuperación',
      body: '<p class="muted small">El código anterior dejará de funcionar.</p><label>Tu contraseña<input name="pw" type="password" required autocomplete="current-password"></label>',
      actions: [{ label: 'Cancelar' }, { label: 'Generar', cls: 'btn-primary', onClick: async fm => {
        const r = await Vortex.call('auth.newRecoveryCode', { password: fm.pw.value });
        setTimeout(() => App.showRecoveryCode(r.code, false), 0);
      } }]
    }));
    $('#btn-reset', el).addEventListener('click', () => dialog({
      title: 'Borrar todos los datos',
      body: '<p>Se eliminarán productos, ventas, tickets, finanzas, cortes, trabajadores y la configuración de este dispositivo. <strong>No se puede deshacer.</strong></p><label>Escribe tu contraseña para confirmar<input name="pw" type="password" required autocomplete="current-password"></label>',
      actions: [{ label: 'Cancelar' }, { label: 'Borrar todo', cls: 'btn-danger', onClick: async fm => {
        await Vortex.call('data.reset', { password: fm.pw.value });
        pos.cart = [];
        setTimeout(() => { history.replaceState(null, '', '#/'); App.showSetup(); }, 0);
      } }]
    }));
  }

  // =========================== TRABAJADORES (solo administrador) ===========================
  const initials = n => (n || '?').trim().split(/\s+/).slice(0, 2).map(w => w.charAt(0).toUpperCase()).join('');
  const PIN_INPUT = 'type="password" inputmode="numeric" pattern="[0-9]{4,8}" minlength="4" maxlength="8" autocomplete="new-password"';

  async function usuarios(el) {
    const users = await api('users.list');
    const workers = users.filter(u => !u.isAdmin);
    el.innerHTML = `
      <p class="muted small">Los trabajadores pueden vender, ver y agregar productos, surtir inventario, ver tickets y hacer cortes de caja. No ven finanzas, ganancias, sueldos ni configuración.</p>
      <ul class="list" id="u-list">${users.map(u => `<li><button type="button" class="item" data-id="${u.id}">
          <span class="person grow"><span class="avatar" aria-hidden="true">${esc(initials(u.name))}</span>
            <span class="grow"><span class="title">${esc(u.name)}</span><br>
            <span class="meta">@${esc(u.username)}${u.salary > 0 ? ' · Sueldo ' + money(u.salary) : ''}${u.lastLogin ? ' · Último acceso ' + esc(dateTime(u.lastLogin)) : ''}</span></span></span>
          <span class="tag ${u.isAdmin ? 'admin' : !u.active ? 'off' : ''}">${u.isAdmin ? 'Administrador' : !u.active ? 'Desactivado' : u.locked ? 'Bloqueado' : 'Trabajador'}</span>
        </button></li>`).join('')}</ul>
      ${workers.length ? '' : `<div class="empty-state"><p>Aún no tienes trabajadores registrados. Crea una cuenta para cada persona que atiende el negocio.</p></div>`}
      <button class="btn btn-primary btn-block" type="button" id="u-add-main">Agregar trabajador</button>
      <button class="fab" type="button" id="u-add" aria-label="Agregar trabajador">${ICON_PLUS}</button>`;

    const addWorker = () => dialog({
      title: 'Nuevo trabajador',
      body: `<label>Nombre<input name="name" required maxlength="40" autocomplete="off"></label>
             <label>Usuario<input name="user" required minlength="3" maxlength="30" pattern="[A-Za-z0-9._\\-]{3,30}" autocapitalize="none" autocomplete="off"></label>
             <label>PIN de acceso<input name="pin" ${PIN_INPUT} required></label>
             <p class="field-help">De 4 a 8 dígitos, sin secuencias como 1234. Entrégaselo en persona.</p>
             <label>Sueldo por periodo (opcional)<input name="salary" type="number" inputmode="decimal" min="0" step="0.01"></label>`,
      actions: [{ label: 'Cancelar' }, { label: 'Crear cuenta', cls: 'btn-primary', onClick: async f => {
        const u = await Vortex.call('users.save', { id: 0, name: f.name.value, user: f.user.value, pin: f.pin.value, salary: f.salary.value || 0 });
        toast('Cuenta creada para ' + u.name);
        setTimeout(() => App.refresh(), 0);
      } }]
    });
    $('#u-add', el).addEventListener('click', addWorker);
    $('#u-add-main', el).addEventListener('click', addWorker);

    $('#u-list', el).addEventListener('click', e => {
      const b = e.target.closest('[data-id]');
      if (!b) return;
      const u = users.find(x => x.id === +b.dataset.id);
      if (u.isAdmin) { toast('Tu contraseña se cambia desde el menú: Cambiar mi contraseña'); return; }
      workerMenu(u);
    });
  }

  async function workerMenu(u) {
    const v = await dialog({
      title: u.name,
      body: `<p class="muted small">@${esc(u.username)} · ${u.active ? 'Cuenta activa' : 'Cuenta desactivada'}${u.locked ? ' · bloqueada por intentos fallidos' : ''}</p>`,
      actions: [
        { label: 'Pagar sueldo', value: 'pay' },
        { label: 'Editar', value: 'edit' },
        { label: 'Cambiar PIN', value: 'pin' },
        { label: 'Eliminar', value: 'del', cls: 'btn-danger' },
        { label: 'Cerrar', cls: 'btn-primary' }
      ]
    });
    if (v === 'pay') return payDialog(u);
    if (v === 'edit') return editDialog(u);
    if (v === 'pin') return dialog({
      title: 'Nuevo PIN para ' + u.name,
      body: `<label>Nuevo PIN<input name="pin" ${PIN_INPUT} required></label><p class="field-help">También desbloquea la cuenta si tenía intentos fallidos.</p>`,
      actions: [{ label: 'Cancelar' }, { label: 'Guardar', cls: 'btn-primary', onClick: async f => {
        toast(await Vortex.call('users.resetPin', { id: u.id, pin: f.pin.value }));
        setTimeout(() => App.refresh(), 0);
      } }]
    });
    if (v === 'del') {
      if (!await confirmDialog('Eliminar cuenta', `¿Eliminar la cuenta de ${u.name}? Sus ventas registradas se conservan.`, 'Eliminar', true)) return;
      await api('users.delete', { id: u.id });
      toast('Cuenta eliminada');
      App.refresh();
    }
  }

  function editDialog(u) {
    return dialog({
      title: 'Editar ' + u.name,
      body: `<label>Nombre<input name="name" required maxlength="40" value="${esc(u.name)}"></label>
             <label>Sueldo por periodo<input name="salary" type="number" inputmode="decimal" min="0" step="0.01" value="${u.salary || ''}"></label>
             <label class="check"><input type="checkbox" name="active" ${u.active ? 'checked' : ''}> Cuenta activa (puede iniciar sesión)</label>`,
      actions: [{ label: 'Cancelar' }, { label: 'Guardar', cls: 'btn-primary', onClick: async f => {
        await Vortex.call('users.save', { id: u.id, name: f.name.value, salary: f.salary.value || 0, active: f.active.checked });
        toast('Datos actualizados');
        setTimeout(() => App.refresh(), 0);
      } }]
    });
  }

  function payDialog(u) {
    return dialog({
      title: 'Pago a ' + u.name,
      body: `<fieldset><legend>Concepto</legend><div class="chips">
               <label class="chip"><input type="radio" name="kind" value="Sueldos" checked><span>Sueldo</span></label>
               <label class="chip"><input type="radio" name="kind" value="Comisiones"><span>Comisión</span></label>
             </div></fieldset>
             <label>Monto<input name="amount" type="number" inputmode="decimal" min="0.01" step="0.01" required value="${u.salary || ''}"></label>
             <label>Nota (opcional)<input name="note" maxlength="60" placeholder="Semana del 1 al 7"></label>
             <p class="muted small">Se registra como gasto en Finanzas y se descuenta de la caja.</p>`,
      actions: [{ label: 'Cancelar' }, { label: 'Registrar pago', cls: 'btn-primary', onClick: async f => {
        const amount = num(f.amount.value);
        if (!(amount > 0)) throw new Error('Monto inválido');
        await Vortex.call('users.paySalary', { id: u.id, amount, kind: f.kind.value, note: f.note.value });
        toast('Pago registrado en Finanzas');
      } }]
    });
  }

  window.Views = { dashboard, vender, inventario, producto, ia, finanzas, tickets, ticket, cortes, configuracion, usuarios, resetSession() { pos.cart = []; pos.query = ''; chat.length = 1; } };
})();
