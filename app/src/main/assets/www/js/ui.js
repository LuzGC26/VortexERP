/* Utilidades de interfaz: formato, escape de HTML, diálogos, notificaciones y gráficas (Canvas). */
(function () {
  'use strict';

  const moneyFmt = new Intl.NumberFormat('es-MX', { style: 'currency', currency: 'MXN', minimumFractionDigits: 2 });
  const dateTimeFmt = new Intl.DateTimeFormat('es-MX', { day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false });
  const dateFmt = new Intl.DateTimeFormat('es-MX', { day: '2-digit', month: 'short', year: 'numeric' });

  const $ = (sel, root) => (root || document).querySelector(sel);
  const $$ = (sel, root) => Array.from((root || document).querySelectorAll(sel));

  /** Escapa texto antes de insertarlo como HTML (evita inyección/XSS). */
  function esc(v) {
    return String(v == null ? '' : v)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  const money = v => moneyFmt.format(Number(v) || 0);
  const dateTime = ts => dateTimeFmt.format(new Date(ts)).replace(',', '');
  const date = ts => dateFmt.format(new Date(ts));
  const iso = ts => new Date(ts).toISOString();
  const folio = id => '#' + String(id).padStart(5, '0');
  const num = v => {
    if (v == null) return NaN;
    const n = parseFloat(String(v).replace(/[$\s]/g, '').replace(',', '.'));
    return Number.isFinite(n) ? n : NaN;
  };

  function stockStatus(p) {
    if (p.stock <= 0) return 'out';
    if (p.stock <= p.minStock) return 'low';
    if (p.stock <= p.minStock * 2) return 'medium';
    return 'ok';
  }
  const stockLabel = { ok: 'Stock óptimo', medium: 'Stock medio', low: 'Stock bajo – surtir pronto', out: 'Agotado' };

  // ---------- Notificaciones ----------
  let toastTimer = null;
  function toast(msg, isError) {
    const t = $('#toast');
    t.value = msg;
    t.textContent = msg;
    t.classList.toggle('error', !!isError);
    t.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => t.classList.remove('show'), 3200);
  }

  let busyCount = 0;
  function busy(on) {
    busyCount = Math.max(0, busyCount + (on ? 1 : -1));
    $('#loader').hidden = busyCount === 0;
  }

  /** Llama al puente mostrando indicador de carga y errores amigables. */
  async function api(method, args, opts) {
    const o = opts || {};
    busy(true);
    try {
      return await Vortex.call(method, args);
    } catch (e) {
      if (!o.silent) toast(e.message || 'Ocurrió un error', true);
      if (/sesión expiró/i.test(e.message || '')) window.App && App.showLogin();
      throw e;
    } finally {
      busy(false);
    }
  }

  /**
   * Marca botones como ocupados mientras se procesa algo (evita dobles toques y
   * muestra que la app está trabajando). Devuelve una función para restaurarlos.
   */
  function working(buttons, label) {
    const list = [].concat(buttons).filter(Boolean);
    const saved = list.map(b => [b, b.textContent, b.disabled]);
    list.forEach(b => { b.disabled = true; });
    if (list[0] && label) { list[0].textContent = label; list[0].setAttribute('aria-busy', 'true'); }
    return () => saved.forEach(([b, t, d]) => { b.textContent = t; b.disabled = d; b.removeAttribute('aria-busy'); });
  }

  // ---------- Diálogo HTML5 ----------
  /**
   * Abre el <dialog> con contenido y botones.
   * actions: [{label, value, cls, onClick(form) -> false para mantener abierto}]
   * Devuelve una Promise con el value del botón usado (o null si se canceló).
   */
  let finishActive = null; // termina la promesa del diálogo abierto actualmente

  function dialog({ title, body, actions, onOpen }) {
    const dlg = $('#dialog');
    // Si había otro diálogo abierto, su promesa se resuelve aquí (no esperamos su evento "close",
    // que el navegador entrega de forma asíncrona y podría confundirse con el del diálogo nuevo).
    if (finishActive) finishActive(null);
    if (dlg.open) dlg.close();
    $('#dialog-title').textContent = title || '';
    const bodyEl = $('#dialog-body');
    bodyEl.innerHTML = '';
    if (typeof body === 'string') bodyEl.innerHTML = body; else if (body) bodyEl.appendChild(body);
    $('#dialog-error').textContent = '';
    const bar = $('#dialog-actions');
    bar.innerHTML = '';
    return new Promise(resolve => {
      let done = false;
      const finish = value => {
        if (done) return;
        done = true;
        if (finishActive === finish) finishActive = null;
        dlg.removeEventListener('close', onClose);
        resolve(value);
      };
      // Cierre externo (Esc, botón atrás, cambio de pantalla). Se ignoran eventos atrasados
      // de un diálogo anterior: si el <dialog> sigue abierto, ese "close" no es de este.
      const onClose = () => { if (!dlg.open) finish(null); };
      finishActive = finish;
      dlg.addEventListener('close', onClose);
      (actions || [{ label: 'Cerrar', value: 'close' }]).forEach(a => {
        const b = document.createElement('button');
        b.type = 'button';
        b.className = 'btn ' + (a.cls || '');
        b.textContent = a.label;
        b.addEventListener('click', async () => {
          if (a.onClick) {
            if (b.disabled) return;
            $('#dialog-error').textContent = '';
            const restore = working([b, ...$$('#dialog-actions button').filter(x => x !== b)], 'Procesando…');
            try {
              const keep = await a.onClick($('#dialog-form'));
              if (keep === false) { restore(); return; }
            } catch (e) {
              restore();
              $('#dialog-error').textContent = e.message || 'Error';
              return;
            }
          }
          if (done) return;
          finish(a.value || a.label);
          dlg.close();
        });
        bar.appendChild(b);
      });
      dlg.showModal();
      if (onOpen) onOpen(bodyEl);
      const first = bodyEl.querySelector('input, select, textarea');
      if (first) setTimeout(() => first.focus(), 50);
    });
  }

  function confirmDialog(title, message, okLabel, danger) {
    return dialog({
      title,
      body: '<p class="pre">' + esc(message) + '</p>',
      actions: [
        { label: 'Cancelar', value: 'no' },
        { label: okLabel || 'Aceptar', value: 'yes', cls: danger ? 'btn-danger' : 'btn-primary' }
      ]
    }).then(v => v === 'yes');
  }

  function dialogError(msg) { $('#dialog-error').textContent = msg; }

  // Enter dentro de un diálogo = botón principal (el último), con su validación.
  document.addEventListener('DOMContentLoaded', () => {
    $('#dialog-form').addEventListener('submit', e => {
      e.preventDefault();
      const btns = $$('#dialog-actions button');
      if (btns.length) btns[btns.length - 1].click();
    });
  });

  // ---------- Gráficas con <canvas> ----------
  // Paleta sobria: azules y grises azulados de baja saturación.
  const PASTELS = ['#1D5BA8', '#5B8FD1', '#9DBDE6', '#0F2D57', '#7C93B3', '#C9DAF0', '#3A74BF', '#B3C2D6'];
  const CHART = { bar: '#BCD1EC', barToday: '#1D5BA8', grid: '#E9EEF5', label: '#5E6E84', value: '#0F2D57', track: '#E9EEF5' };
  const FONT = '"Source Sans", "Segoe UI", Roboto, sans-serif';

  function setupCanvas(canvas, height) {
    const dpr = window.devicePixelRatio || 1;
    const w = canvas.clientWidth || canvas.parentElement.clientWidth || 300;
    canvas.width = Math.round(w * dpr);
    canvas.height = Math.round(height * dpr);
    canvas.style.height = height + 'px';
    const ctx = canvas.getContext('2d');
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    return { ctx, w, h: height };
  }

  /** Barras verticales; el último valor (hoy) se resalta en azul. */
  function barChart(canvas, labels, values) {
    const { ctx, w, h } = setupCanvas(canvas, 180);
    const max = Math.max(1, ...values);
    const top = 20, bottom = 24, n = values.length;
    const slot = w / n, bw = Math.min(28, slot * 0.5);
    const plotH = h - top - bottom;
    // Líneas guía discretas
    ctx.strokeStyle = CHART.grid; ctx.lineWidth = 1;
    [0, 0.5, 1].forEach(f => {
      const y = Math.round(top + plotH * (1 - f)) + 0.5;
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke();
    });
    ctx.textAlign = 'center';
    values.forEach((v, i) => {
      const today = i === n - 1;
      const x = slot * i + (slot - bw) / 2;
      const bh = Math.max(v > 0 ? 3 : 0, plotH * (v / max));
      const y = top + plotH - bh;
      ctx.fillStyle = today ? CHART.barToday : CHART.bar;
      const r = Math.min(4, bw / 2, bh);
      ctx.beginPath();
      ctx.moveTo(x, top + plotH); ctx.lineTo(x, y + r); ctx.quadraticCurveTo(x, y, x + r, y);
      ctx.lineTo(x + bw - r, y); ctx.quadraticCurveTo(x + bw, y, x + bw, y + r); ctx.lineTo(x + bw, top + plotH);
      ctx.closePath(); ctx.fill();
      ctx.font = (today ? '600 ' : '') + '12px ' + FONT;
      ctx.fillStyle = today ? CHART.value : CHART.label;
      ctx.fillText(labels[i], x + bw / 2, h - 6);
      if (v > 0) {
        ctx.font = '12px ' + FONT;
        ctx.fillStyle = today ? CHART.value : CHART.label;
        ctx.fillText(Math.round(v).toLocaleString('es-MX'), x + bw / 2, y - 6);
      }
    });
  }

  /** Dona de proporciones con el total al centro. */
  function donutChart(canvas, values, centerText) {
    const size = 150;
    const { ctx, w, h } = setupCanvas(canvas, size);
    const total = values.reduce((a, b) => a + b, 0);
    const cx = w / 2, cy = h / 2, r = Math.min(w, h) / 2 - 10;
    ctx.lineWidth = 14;
    ctx.strokeStyle = CHART.track;
    ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.stroke();
    if (total > 0) {
      let a = -Math.PI / 2;
      const gapA = values.length > 1 ? 0.03 : 0;
      values.forEach((v, i) => {
        const da = (v / total) * Math.PI * 2;
        ctx.strokeStyle = PASTELS[i % PASTELS.length];
        ctx.beginPath(); ctx.arc(cx, cy, r, a + gapA / 2, a + da - gapA / 2); ctx.stroke();
        a += da;
      });
    }
    ctx.textAlign = 'center'; ctx.textBaseline = 'middle';
    ctx.fillStyle = CHART.label;
    ctx.font = '12px ' + FONT;
    ctx.fillText('Total', cx, cy - 10);
    ctx.fillStyle = CHART.value;
    ctx.font = '700 16px ' + FONT;
    ctx.fillText(centerText || '$0.00', cx, cy + 8);
  }

  window.UI = { working,
    $, $$, esc, money, dateTime, date, iso, folio, num, stockStatus, stockLabel,
    toast, busy, api, dialog, confirmDialog, dialogError, barChart, donutChart, PASTELS
  };
})();
