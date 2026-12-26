import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { invoke } from "@tauri-apps/api/core";

export type Language = "es" | "en";

const STORAGE_KEY = "pgslate-lang";

function detectInitialLang(): Language {
  try {
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved === "es" || saved === "en") return saved;
  } catch {
    // ignore storage errors
  }
  return "en";
}

let currentLang: Language = detectInitialLang();

export function getLang(): Language {
  return currentLang;
}

export function trNow(es: string, en: string): string {
  return currentLang === "es" ? es : en;
}

function syncBackendLang(lang: Language) {
  try {
    if (typeof window !== "undefined" && "__TAURI_INTERNALS__" in window) {
      void invoke("set_language", { lang }).catch(() => {});
    }
  } catch {
    // ignore outside Tauri runtime
  }
}

interface I18nContextValue {
  lang: Language;
  setLang: (lang: Language) => void;
  toggleLang: () => void;
  tr: (es: string, en: string) => string;
}

const I18nContext = createContext<I18nContextValue>({
  lang: currentLang,
  setLang: () => {},
  toggleLang: () => {},
  tr: (es, en) => (currentLang === "es" ? es : en),
});

export function I18nProvider({ children }: { children: React.ReactNode }) {
  const [lang, setLangState] = useState<Language>(() => currentLang);

  useEffect(() => {
    currentLang = lang;
    try {
      localStorage.setItem(STORAGE_KEY, lang);
    } catch {
      // ignore storage errors
    }
    document.documentElement.lang = lang;
    syncBackendLang(lang);
  }, [lang]);

  const setLang = useCallback((next: Language) => {
    currentLang = next;
    setLangState(next);
  }, []);

  const toggleLang = useCallback(() => {
    setLangState((prev) => {
      const next = prev === "es" ? "en" : "es";
      currentLang = next;
      return next;
    });
  }, []);

  const tr = useCallback(
    (es: string, en: string) => (lang === "es" ? es : en),
    [lang],
  );

  const value = useMemo(
    () => ({ lang, setLang, toggleLang, tr }),
    [lang, setLang, toggleLang, tr],
  );

  return <I18nContext.Provider value={value}>{children}</I18nContext.Provider>;
}

export function useI18n(): I18nContextValue {
  return useContext(I18nContext);
}
