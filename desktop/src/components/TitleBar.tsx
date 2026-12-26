import { useEffect, useState } from "react";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { isTauriRuntime } from "../api";
import { useI18n } from "../i18n";

export function handleWindowDragMouseDown(e: React.MouseEvent<HTMLElement>) {
  if (!isTauriRuntime() || e.button !== 0) return;
  const target = e.target as HTMLElement;
  if (target.closest("button, input, select, textarea, a, [role='button']")) return;
  const win = getCurrentWindow();
  if (e.detail === 2) {
    void win.toggleMaximize();
  } else {
    void win.startDragging();
  }
}

export function WindowControls() {
  const [maximized, setMaximized] = useState(false);
  const { tr } = useI18n();
  const tauri = isTauriRuntime();

  useEffect(() => {
    if (!tauri) return;
    const win = getCurrentWindow();
    let active = true;
    void win.isMaximized().then((v) => {
      if (active) setMaximized(v);
    });
    const unlistenPromise = win.onResized(async () => {
      try {
        const v = await win.isMaximized();
        if (active) setMaximized(v);
      } catch {
        // ignore
      }
    });
    return () => {
      active = false;
      void unlistenPromise.then((fn) => fn());
    };
  }, [tauri]);

  if (!tauri) return null;

  const win = getCurrentWindow();

  return (
    <div className="win-controls">
      <button
        type="button"
        className="win-ctrl-btn"
        onClick={() => void win.minimize()}
        aria-label={tr("Minimizar", "Minimize")}
        title={tr("Minimizar", "Minimize")}
      >
        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
          <path d="M1.5 5h7" stroke="currentColor" strokeWidth="1.15" strokeLinecap="round" />
        </svg>
      </button>

      <button
        type="button"
        className="win-ctrl-btn"
        onClick={() => void win.toggleMaximize()}
        aria-label={maximized ? tr("Restaurar", "Restore") : tr("Maximizar", "Maximize")}
        title={maximized ? tr("Restaurar", "Restore") : tr("Maximizar", "Maximize")}
      >
        {maximized ? (
          <svg width="10" height="10" viewBox="0 0 10 10" fill="none" aria-hidden="true">
            <path
              d="M3 1.5h5.5V7M1.5 3h5.5v5.5H1.5z"
              stroke="currentColor"
              strokeWidth="1.1"
            />
          </svg>
        ) : (
          <svg width="10" height="10" viewBox="0 0 10 10" fill="none" aria-hidden="true">
            <rect x="1.5" y="1.5" width="7" height="7" rx="1" stroke="currentColor" strokeWidth="1.1" />
          </svg>
        )}
      </button>

      <button
        type="button"
        className="win-ctrl-btn win-ctrl-close"
        onClick={() => void win.close()}
        aria-label={tr("Cerrar", "Close")}
        title={tr("Cerrar", "Close")}
      >
        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
          <path
            d="M2 2l6 6M8 2l-6 6"
            stroke="currentColor"
            strokeWidth="1.15"
            strokeLinecap="round"
          />
        </svg>
      </button>
    </div>
  );
}
