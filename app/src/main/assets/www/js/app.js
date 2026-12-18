/* Arranque, sesión, navegación (History API + hash) y botón "atrás" de Android. */
(function () {
  'use strict';
  const { $, $$, toast, api, dialog } = UI;

  const TABS = { dashboard: 'Inicio', vender: 'Punto de Venta', inventario: 'Inventario', ia: 'Asistente IA' };
  const SUBS = { finanzas: 'Finanzas', tickets: 'Historial de Tickets', ticket: 'Ticket', cortes: 'Corte de Caja', configuracion: 'Configuración', producto: 'Producto', usuarios: 'Trabajadores' };
  /** Pantallas exclusivas del administrador (el permiso real se valida en Kotlin). */
  const ADMIN_ONLY = new Set(['finanzas', 'configuracion', 'ia', 'usuarios']);

  let session = null;      // { user, name, role, isAdmin, business }
  let renderSeq = 0;

  const App = {
    setTitle(t) { $('#page-title').textContent = t; document.title = t + ' · Vortex ERP'; },

    updateHeader(business) {
      if (business && session) session.business = business;
      $('#drawer-business').textContent = session ? session.business : '';
      $('#drawer-user').textContent = session ? session.name + ' · ' + (session.isAdmin ? 'Administrador' : 'Trabajador') : '';
      $('#drawer-initial').textContent = session ? (session.business || 'V').trim().charAt(0).toUpperCase() : '';
      $('#btn-change-secret').textContent = session && !session.isAdmin ? 'Cambiar mi PIN' : 'Cambiar mi contraseña';
    },

    get session() { return session; },

    showScreen(id) {
      ['#setup', '#login', '#app'].forEach(x => { $(x).hidden = x !== id; });
      document.body.classList.toggle('on-login', id === '#login');
      document.body.classList.toggle('on-setup', id === '#setup');
    },

    showSetup() {
      session = null;
      Views.resetSession();
      closeDrawer();
      $('#setup-form').reset();
      $('#setup-error').textContent = '';
      App.showScreen('#setup');
      $('#setup-form').business.focus();
    },

    async showLogin() {
      session = null;
      Views.resetSession();
      closeDrawer();
      let st = {};
      try { st = await api('auth.state', {}, { silent: true }); } catch (_) {}
      if (st.needsSetup) { App.showSetup(); return; }
      App.showScreen('#login');
      $('#login-business').textContent = st.business || '';
      $('#login-user').value = st.lastUser || '';
      $('#login-secret').value = '';
      (st.lastUser ? $('#login-secret') : $('#login-user')).focus();
    },

    startApp(sess) {
      session = sess;
      App.showScreen('#app');
      $('#app').classList.toggle('is-worker', !sess.isAdmin);
      App.updateHeader();
      if (!location.hash || location.hash === '#' || location.hash === '#/') location.replace('#/dashboard');
      else route();
    },

    refresh() { route(); }
  };
  window.App = App;

  // ---------- Router ----------
  function parseHash() {
    const raw = location.hash.replace(/^#\/?/, '');
    const [path, qs] = raw.split('?');
    const [name, param] = path.split('/');
    return { name: name || 'dashboard', param, query: new URLSearchParams(qs || '') };
  }

  async function route() {
    if (!session) return;
    const { name, param, query } = parseHash();
    const isTab = name in TABS;
    const view = Views[name];
    if (!view || (ADMIN_ONLY.has(name) && !session.isAdmin)) { location.replace('#/dashboard'); return; }
    const seq = ++renderSeq;

    closeDrawer();
    if ($('#dialog').open) $('#dialog').close();
    $('#app').classList.toggle('sub', !isTab);
    $('#btn-back').hidden = isTab;
    $('#btn-menu').hidden = !isTab;
    App.setTitle(TABS[name] || SUBS[name] || 'Vortex ERP');
    $$('.bottom-nav a').forEach(a => {
      if (a.dataset.tab === name) a.setAttribute('aria-current', 'page'); else a.removeAttribute('aria-current');
    });

    // Se pinta en un contenedor nuevo para no mezclar resultados de navegaciones rápidas.
    const main = $('#view');
    const el = document.createElement('div');
    el.className = 'stack';
    try {
      await view(el, param, query);
      if (seq !== renderSeq) return;
      main.replaceChildren(el);
      window.scrollTo(0, 0);
    } catch (e) {
      if (seq !== renderSeq) return;
      const msg = document.createElement('p');
      msg.className = 'empty';
      msg.textContent = 'No se pudo cargar esta pantalla. ' + (e.message || '');
      const retry = document.createElement('button');
      retry.className = 'btn';
      retry.type = 'button';
      retry.textContent = 'Reintentar';
      retry.addEventListener('click', route);
      main.replaceChildren(msg, retry);
    }
  }

  // ---------- Menú lateral ----------
  function openDrawer() {
    $('#drawer').hidden = false; $('#scrim').hidden = false;
    $('#btn-menu').setAttribute('aria-expanded', 'true');
  }
  function closeDrawer() {
    $('#drawer').hidden = true; $('#scrim').hidden = true;
    $('#btn-menu').setAttribute('aria-expanded', 'false');
  }

  async function syncNow() {
    closeDrawer();
    const s = await api('settings.get');
    if (!s.firebaseConfigured) {
      const v = await dialog({
        title: 'Firebase no configurado',
        body: '<p>Tus datos están seguros en el dispositivo (Room). Para respaldarlos en la nube, captura los datos de tu proyecto Firebase en Configuración.</p>',
        actions: [{ label: 'Cerrar' }, { label: 'Ir a Configuración', value: 'go', cls: 'btn-primary' }]
      });
      if (v === 'go') location.hash = '#/configuracion';
      return;
    }
    toast('Sincronizando con Firebase…');
    try {
      const r = await api('sync.upload');
      toast(`Respaldo en la nube completado (${r.count} registros)`);
    } catch (_) {}
  }

  async function logout() {
    closeDrawer();
    const ok = await UI.confirmDialog('Cerrar sesión', '¿Deseas cerrar tu sesión?', 'Cerrar sesión', true);
    if (!ok) return;
    await api('auth.logout');
    history.replaceState(null, '', '#/');
    App.showLogin();
  }

  // ---------- Primer arranque, login y recuperación ----------
  function bindLogin() {
    $('#setup-form').addEventListener('submit', async e => {
      e.preventDefault();
      const f = e.target, err = $('#setup-error');
      err.textContent = '';
      $$('input', f).forEach(i => i.setAttribute('aria-invalid', String(!i.checkValidity())));
      const pw = f.password.value;
      if (!f.business.value.trim() || !f.name.value.trim()) { err.textContent = 'Escribe el nombre del negocio y tu nombre'; return; }
      if (!f.user.checkValidity()) { err.textContent = 'El usuario debe tener de 3 a 30 caracteres: letras, números, punto o guion'; return; }
      if (pw.length < 8 || !/[A-Za-z]/.test(pw) || !/\d/.test(pw)) { err.textContent = 'La contraseña debe tener al menos 8 caracteres, con letras y números'; return; }
      if (pw !== f.password2.value) { f.password2.setAttribute('aria-invalid', 'true'); err.textContent = 'Las contraseñas no coinciden'; return; }
      const btn = f.querySelector('button[type=submit]');
      if (btn.disabled) return;
      const restore = UI.working(btn, 'Creando tu negocio…');
      try {
        const r = await api('auth.setup', {
          business: f.business.value, name: f.name.value, user: f.user.value, password: pw, cash: f.cash.value || 0
        }, { silent: true });
        f.reset();
        restore();
        await showRecoveryCode(r.recoveryCode, true);
        App.startApp(r.session);
      } catch (ex) { restore(); err.textContent = ex.message; }
    });

    $('#login-form').addEventListener('submit', async e => {
      e.preventDefault();
      const user = $('#login-user').value.trim();
      const secret = $('#login-secret').value;
      const err = $('#login-error');
      err.textContent = '';
      if (!user || !secret) { err.textContent = 'Escribe tu usuario y tu contraseña o PIN'; return; }
      const btn = $('#login-form button[type=submit]');
      if (btn.disabled) return;
      const restore = UI.working(btn, 'Verificando…');
      try {
        const r = await api('auth.login', { user, secret }, { silent: true });
        $('#login-secret').value = '';
        restore();
        App.startApp(r);
      } catch (ex) {
        restore();
        err.textContent = ex.message;
        $('#login-secret').value = '';
      }
    });

    document.addEventListener('click', e => {
      const a = e.target.closest('[data-action]');
      if (!a) return;
      const act = a.dataset.action;
      if (act === 'open-recover') openRecover();
      else if (act === 'change-secret') changeSecret();
      else if (act === 'sync') syncNow();
      else if (act === 'logout') logout();
    });
  }

  /** Muestra el código de recuperación del administrador (solo se ve una vez). */
  function showRecoveryCode(code, first) {
    return dialog({
      title: 'Guarda tu código de recuperación',
      body: `<p>${first ? 'Tu negocio quedó listo. ' : ''}Si olvidas tu contraseña de administrador, este código es la única forma de recuperarla. Anótalo y guárdalo en un lugar seguro.</p>
             <p class="code-box">${UI.esc(code)}</p>
             <p class="muted small">Por seguridad no se volverá a mostrar. Puedes generar uno nuevo en Configuración.</p>`,
      actions: [{ label: 'Ya lo guardé', cls: 'btn-primary', value: 'ok' }]
    });
  }
  App.showRecoveryCode = showRecoveryCode;

  function openRecover() {
    dialog({
      title: 'Recuperar acceso de administrador',
      body: `<p class="muted small">Usa el código de recuperación que se mostró al crear el negocio.</p>
             <label>Código de recuperación<input name="code" required autocapitalize="characters" autocomplete="off" placeholder="XXXX-XXXX-XXXX"></label>
             <label>Nueva contraseña<input name="pw" type="password" required minlength="8" autocomplete="new-password"></label>
             <label>Confirmar contraseña<input name="pw2" type="password" required minlength="8" autocomplete="new-password"></label>`,
      actions: [
        { label: 'Cancelar' },
        { label: 'Restablecer', cls: 'btn-primary', onClick: async f => {
            if (f.pw.value !== f.pw2.value) throw new Error('Las contraseñas no coinciden');
            const r = await Vortex.call('auth.recover', { code: f.code.value, password: f.pw.value });
            $('#login-user').value = r.user;
            setTimeout(async () => {
              await showRecoveryCode(r.recoveryCode, false);
              toast('Contraseña actualizada. Ya puedes iniciar sesión.');
            }, 0);
          } }
      ]
    });
  }

  function changeSecret() {
    closeDrawer();
    const admin = session && session.isAdmin;
    const kind = admin ? 'contraseña' : 'PIN';
    const input = admin
      ? 'type="password" minlength="8" maxlength="64" autocomplete="new-password"'
      : 'type="password" inputmode="numeric" pattern="[0-9]{4,8}" maxlength="8" autocomplete="new-password"';
    dialog({
      title: 'Cambiar mi ' + kind,
      body: `<label>${admin ? 'Contraseña' : 'PIN'} actual<input name="cur" type="password" required autocomplete="current-password"></label>
             <label>Nuevo ${kind}<input name="nw" ${input} required></label>
             <p class="field-help">${admin ? 'Mínimo 8 caracteres, con letras y números.' : 'De 4 a 8 dígitos, sin secuencias como 1234.'}</p>
             <label>Confirmar<input name="nw2" ${input} required></label>`,
      actions: [
        { label: 'Cancelar' },
        { label: 'Guardar', cls: 'btn-primary', onClick: async f => {
            if (f.nw.value !== f.nw2.value) throw new Error('No coinciden');
            toast(await Vortex.call('auth.changeSecret', { current: f.cur.value, new: f.nw.value }));
          } }
      ]
    });
  }

  // ---------- Botón atrás de Android ----------
  Vortex.handleBack = function () {
    const dlg = $('#dialog');
    if (dlg.open) { dlg.close(); return true; }
    if (!$('#drawer').hidden) { closeDrawer(); return true; }
    if (!session) return false;
    const { name } = parseHash();
    if (!(name in TABS)) { history.back(); return true; }
    if (name !== 'dashboard') { location.hash = '#/dashboard'; return true; }
    return false;
  };

  // Al volver a la app (p. ej. después de compartir un ticket) se refrescan los datos.
  Vortex.onResume = function () {
    if (session && !$('#dialog').open) {
      const { name } = parseHash();
      if (name === 'dashboard' || name === 'ia') route();
    }
  };

  // ---------- Inicio ----------
  async function boot() {
    bindLogin();
    $('#btn-menu').addEventListener('click', openDrawer);
    $('#scrim').addEventListener('click', closeDrawer);
    $('#btn-back').addEventListener('click', () => history.back());
    $('#drawer').addEventListener('click', e => { if (e.target.closest('a')) closeDrawer(); });
    window.addEventListener('hashchange', route);
    window.addEventListener('online', () => toast('Conexión restablecida'));
    window.addEventListener('offline', () => toast('Sin conexión: la app sigue funcionando con datos locales'));

    const splashDone = new Promise(r => setTimeout(r, 1500));
    let st = null;
    try { st = await api('auth.state', {}, { silent: true }); } catch (e) { st = null; }
    await splashDone;
    $('#splash').classList.add('out');
    setTimeout(() => $('#splash').remove(), 600);

    if (!st) {
      App.showScreen('#login');
      $('#login-error').textContent = 'No se pudo iniciar el sistema. Cierra y vuelve a abrir la app.';
      return;
    }
    if (st.needsSetup) App.showSetup();
    else if (st.session) App.startApp(st.session);
    else App.showLogin();
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot);
  else boot();
})();
