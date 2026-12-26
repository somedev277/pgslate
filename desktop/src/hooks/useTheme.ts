import { useEffect, useState } from "react";
import type { ThemeMode } from "../types";

const KEY = "pgslate-theme";

export function useTheme() {
  const [mode, setMode] = useState<ThemeMode>(() => {
    const saved = localStorage.getItem(KEY);
    if (saved === "dark" || saved === "light" || saved === "system") return saved;
    return "dark";
  });

  useEffect(() => {
    localStorage.setItem(KEY, mode);
    const apply = () => {
      const resolved =
        mode === "system"
          ? window.matchMedia("(prefers-color-scheme: dark)").matches
            ? "dark"
            : "light"
          : mode;
      document.documentElement.setAttribute("data-theme", resolved);
    };
    apply();
    if (mode === "system") {
      const mq = window.matchMedia("(prefers-color-scheme: dark)");
      mq.addEventListener("change", apply);
      return () => mq.removeEventListener("change", apply);
    }
  }, [mode]);

  const cycleTheme = () => {
    setMode((m) => (m === "dark" ? "light" : m === "light" ? "system" : "dark"));
  };

  return { mode, setMode, cycleTheme };
}
