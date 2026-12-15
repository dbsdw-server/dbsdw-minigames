// A few mesher.js workers that share the 3D map's work: every worker holds the same payload, so any of them can
// mesh any column or far tile. Tasks wait in one queue (the caller puts the nearest first) and go to whichever
// worker has room; a worker answers its tasks in the order it got them.

const IN_FLIGHT = 2; // tasks per worker at once: one running, one waiting, so a worker never idles between tasks

export function createPool(atlasUrl) {
  const size = Math.max(1, Math.min(4, (navigator.hardwareConcurrency || 2) - 1));
  const v = encodeURIComponent(document.body.dataset.v || "");
  const slots = [];
  const queue = [];
  let broken = null;

  const fail = (e) => {
    broken = e;
    for (const s of slots) for (const t of s.waiting.splice(0)) t.reject(e);
    for (const t of queue.splice(0)) t.reject(e);
  };
  for (let i = 0; i < size; i++) {
    const worker = new Worker(new URL(`./mesher.js?v=${v}`, import.meta.url), { type: "module" });
    const slot = { worker, waiting: [] };
    worker.onmessage = ({ data }) => {
      const t = slot.waiting.shift();
      if (!t) return;
      if (data.error) t.reject(new Error(data.error)); else t.resolve(data);
      pump();
    };
    worker.onerror = (e) => { e.preventDefault(); fail(new Error(`3D-werker: ${e.message || "kon niet starten"}`)); };
    worker.onmessageerror = () => fail(new Error("3D-werker: bericht onleesbaar"));
    worker.postMessage({ t: "atlas", url: atlasUrl });
    slots.push(slot);
  }

  function pump() {
    for (;;) {
      if (!queue.length) return;
      let best = null;
      for (const s of slots) if (s.waiting.length < IN_FLIGHT && (!best || s.waiting.length < best.waiting.length)) best = s;
      if (!best) return;
      const t = queue.shift();
      best.waiting.push(t);
      best.worker.postMessage(t.msg);
    }
  }

  return {
    size,
    /** A message every worker gets right away, before any task queued after it (a new world, live changes). */
    broadcast(msg) {
      if (broken) throw broken;
      for (const s of slots) s.worker.postMessage(msg);
    },
    /** Queues a task; resolves with the worker's answer. */
    run(msg) {
      if (broken) return Promise.reject(broken);
      return new Promise((resolve, reject) => { queue.push({ msg, resolve, reject }); pump(); });
    },
    /** Drops queued tasks that no longer matter (an older world); they resolve as {stale: true}. */
    drop(pred) {
      for (let i = queue.length - 1; i >= 0; i--) {
        if (!pred(queue[i].msg)) continue;
        const t = queue.splice(i, 1)[0];
        t.resolve({ id: t.msg.id, stale: true });
      }
    },
    destroy() {
      fail(new Error("closed"));
      for (const s of slots) s.worker.terminate();
    },
  };
}
