/*
 * Puente HTML5 ↔ Android.
 * Vortex.call("modulo.accion", {args}) devuelve una Promise que se resuelve cuando
 * Kotlin (BridgeRouter) termina; los datos viajan como JSON. Incluye timeout para
 * que la interfaz nunca se quede esperando si algo falla del lado nativo.
 */
(function () {
  'use strict';
  const pending = new Map();
  let seq = 0;
  const TIMEOUT_MS = 35000; // Firebase usa 30 s; damos margen.

  function native() {
    if (window.AndroidBridge) return window.AndroidBridge;   // WebView de Android
    if (window.VortexMock) return window.VortexMock;         // Vista previa en navegador (desarrollo)
    return null;
  }

  const Vortex = {
    call(method, args) {
      const bridge = native();
      if (!bridge) return Promise.reject(new Error('El puente nativo no está disponible.'));
      const id = 'c' + (++seq);
      return new Promise((resolve, reject) => {
        const timer = setTimeout(() => {
          pending.delete(id);
          reject(new Error('La operación tardó demasiado. Intenta de nuevo.'));
        }, TIMEOUT_MS);
        pending.set(id, { resolve, reject, timer });
        try {
          bridge.call(id, method, JSON.stringify(args || {}));
        } catch (e) {
          clearTimeout(timer);
          pending.delete(id);
          reject(e);
        }
      });
    },

    /** Llamado desde Kotlin con el resultado (payload siempre es una cadena). */
    __resolve(id, ok, payload) {
      const p = pending.get(id);
      if (!p) return;
      clearTimeout(p.timer);
      pending.delete(id);
      if (!ok) { p.reject(new Error(payload)); return; }
      let data = null;
      try { data = payload ? JSON.parse(payload) : null; }
      catch (e) { p.reject(new Error('Respuesta inválida del sistema.')); return; }
      p.resolve(data);
    },

    share(subject, text) {
      const bridge = native();
      if (bridge && bridge.share) { bridge.share(subject, text); return; }
      if (navigator.share) { navigator.share({ title: subject, text }).catch(() => {}); return; }
      if (navigator.clipboard) navigator.clipboard.writeText(text);
    },

    // Los define app.js
    handleBack() { return false; },
    onResume() {}
  };

  window.Vortex = Vortex;
})();
