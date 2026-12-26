import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";

interface ActiveTooltip {
  text: string;
  rect: DOMRect;
  placement: "top" | "bottom";
  x: number;
  y: number;
  ready: boolean;
}

const OPEN_DELAY_MS = 280;
const WARM_DELAY_MS = 65;
const WARM_WINDOW_MS = 450;
const VIEWPORT_MARGIN = 10;
const OFFSET = 8;

function findTitleTarget(node: EventTarget | null): HTMLElement | null {
  if (!(node instanceof Element)) return null;
  const el = node.closest<HTMLElement>("[title], [data-pgs-title]");
  if (!el) return null;
  if (el.tagName.toLowerCase() === "svg" || el.tagName.toLowerCase() === "title") return null;
  return el;
}

function suppressNativeTitle(el: HTMLElement): string {
  const nativeTitle = el.getAttribute("title");
  if (nativeTitle !== null && nativeTitle.trim().length > 0) {
    el.dataset.pgsTitle = nativeTitle;
    el.removeAttribute("title");
    return nativeTitle.trim();
  }
  return (el.dataset.pgsTitle ?? "").trim();
}

function restoreNativeTitle(el: HTMLElement | null) {
  if (!el) return;
  const saved = el.dataset.pgsTitle;
  if (saved !== undefined) {
    if (!el.hasAttribute("title")) {
      el.setAttribute("title", saved);
    }
    delete el.dataset.pgsTitle;
  }
}

function collectTitleChain(el: HTMLElement): HTMLElement[] {
  const chain: HTMLElement[] = [];
  let cur: HTMLElement | null = el;
  while (cur) {
    if (cur.hasAttribute("title") || cur.dataset.pgsTitle !== undefined) {
      chain.push(cur);
    }
    cur = cur.parentElement;
  }
  return chain;
}

export function TooltipHost() {
  const [tip, setTip] = useState<ActiveTooltip | null>(null);
  const tipRef = useRef<HTMLDivElement | null>(null);
  const targetRef = useRef<HTMLElement | null>(null);
  const suppressedRef = useRef<HTMLElement[]>([]);
  const timerRef = useRef<number | null>(null);
  const lastClosedAtRef = useRef<number>(0);

  useEffect(() => {
    const clearTimer = () => {
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
        timerRef.current = null;
      }
    };

    const observer = new MutationObserver((mutations) => {
      for (const m of mutations) {
        if (m.type !== "attributes" || m.attributeName !== "title") continue;
        const el = m.target;
        if (!(el instanceof HTMLElement)) continue;
        if (!suppressedRef.current.includes(el)) continue;
        const nextTitle = el.getAttribute("title");
        if (nextTitle === null) continue;
        if (nextTitle.trim().length > 0) {
          el.dataset.pgsTitle = nextTitle;
        } else {
          delete el.dataset.pgsTitle;
        }
        el.removeAttribute("title");
      }
    });

    const syncSuppressed = (nextChain: HTMLElement[]) => {
      const prevChain = suppressedRef.current;
      const unchanged =
        prevChain.length === nextChain.length &&
        prevChain.every((el, idx) => el === nextChain[idx]);
      if (unchanged) {
        for (const el of nextChain) {
          suppressNativeTitle(el);
        }
        return;
      }

      observer.disconnect();
      for (const el of prevChain) {
        if (!nextChain.includes(el)) {
          restoreNativeTitle(el);
        }
      }
      suppressedRef.current = nextChain;
      for (const el of nextChain) {
        suppressNativeTitle(el);
        observer.observe(el, { attributes: true, attributeFilter: ["title"] });
      }
    };

    const hide = () => {
      clearTimer();
      setTip((current) => {
        if (current) lastClosedAtRef.current = performance.now();
        return null;
      });
    };

    const release = () => {
      hide();
      targetRef.current = null;
      if (suppressedRef.current.length > 0) {
        observer.disconnect();
        for (const el of suppressedRef.current) {
          restoreNativeTitle(el);
        }
        suppressedRef.current = [];
      }
    };

    const showFor = (el: HTMLElement, immediate = false) => {
      const text = suppressNativeTitle(el);
      if (!text) return;

      syncSuppressed(collectTitleChain(el));
      targetRef.current = el;
      clearTimer();

      const delay = immediate
        ? 0
        : performance.now() - lastClosedAtRef.current < WARM_WINDOW_MS
          ? WARM_DELAY_MS
          : OPEN_DELAY_MS;

      const open = () => {
        if (targetRef.current !== el || !el.isConnected) {
          release();
          return;
        }
        if (document.querySelector(".pgs-select-menu")) {
          hide();
          return;
        }
        const rect = el.getBoundingClientRect();
        if (rect.width === 0 && rect.height === 0) {
          release();
          return;
        }
        const latest = suppressNativeTitle(el) || text;
        const placement: "top" | "bottom" = rect.top < 48 ? "bottom" : "top";
        setTip({
          text: latest,
          rect,
          placement,
          x: 0,
          y: 0,
          ready: false,
        });
      };

      if (delay === 0) open();
      else timerRef.current = window.setTimeout(open, delay);
    };

    const onPointerOver = (e: PointerEvent) => {
      if (e.pointerType === "touch") return;
      const el = findTitleTarget(e.target);
      if (!el) {
        if (targetRef.current || suppressedRef.current.length > 0) release();
        return;
      }
      if (el === targetRef.current) return;
      showFor(el);
    };

    const onPointerOut = (e: PointerEvent) => {
      if (!targetRef.current && suppressedRef.current.length === 0) return;
      const next = findTitleTarget(e.relatedTarget);
      if (next === targetRef.current) return;
      release();
    };

    const onFocusIn = (e: FocusEvent) => {
      const el = findTitleTarget(e.target);
      if (!el || !el.matches(":focus-visible")) return;
      showFor(el, true);
    };

    const onFocusOut = () => {
      if (!targetRef.current) return;
      if (targetRef.current.matches(":hover")) hide();
      else release();
    };

    const onPointerDown = () => hide();
    const onScroll = () => hide();
    const onBlur = () => hide();
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") hide();
    };

    document.addEventListener("pointerover", onPointerOver, true);
    document.addEventListener("pointerout", onPointerOut, true);
    document.addEventListener("pointerdown", onPointerDown, true);
    document.addEventListener("focusin", onFocusIn, true);
    document.addEventListener("focusout", onFocusOut, true);
    document.addEventListener("scroll", onScroll, true);
    document.addEventListener("keydown", onKeyDown, true);
    window.addEventListener("blur", onBlur);

    return () => {
      release();
      document.removeEventListener("pointerover", onPointerOver, true);
      document.removeEventListener("pointerout", onPointerOut, true);
      document.removeEventListener("pointerdown", onPointerDown, true);
      document.removeEventListener("focusin", onFocusIn, true);
      document.removeEventListener("focusout", onFocusOut, true);
      document.removeEventListener("scroll", onScroll, true);
      document.removeEventListener("keydown", onKeyDown, true);
      window.removeEventListener("blur", onBlur);
    };
  }, []);

  useLayoutEffect(() => {
    if (!tip || tip.ready || !tipRef.current) return;
    const tipRect = tipRef.current.getBoundingClientRect();
    const { rect } = tip;

    let placement = tip.placement;
    if (placement === "top" && rect.top - tipRect.height - OFFSET < VIEWPORT_MARGIN) {
      placement = "bottom";
    } else if (
      placement === "bottom" &&
      rect.bottom + tipRect.height + OFFSET > window.innerHeight - VIEWPORT_MARGIN
    ) {
      placement = "top";
    }

    const centeredLeft = rect.left + rect.width / 2 - tipRect.width / 2;
    const clampedLeft = Math.max(
      VIEWPORT_MARGIN,
      Math.min(centeredLeft, window.innerWidth - tipRect.width - VIEWPORT_MARGIN),
    );
    const rawTop =
      placement === "top"
        ? rect.top - tipRect.height - OFFSET
        : rect.bottom + OFFSET;
    const clampedTop = Math.max(
      VIEWPORT_MARGIN,
      Math.min(rawTop, window.innerHeight - tipRect.height - VIEWPORT_MARGIN),
    );

    setTip({
      ...tip,
      placement,
      x: Math.round(clampedLeft),
      y: Math.round(clampedTop),
      ready: true,
    });
  }, [tip]);

  if (!tip) return null;

  return createPortal(
    <div
      ref={tipRef}
      role="tooltip"
      className={`pgs-tooltip ${tip.placement === "top" ? "is-top" : "is-bottom"} ${tip.ready ? "is-ready" : ""}`}
      style={{
        left: `${tip.x}px`,
        top: `${tip.y}px`,
        visibility: tip.ready ? "visible" : "hidden",
      }}
    >
      {tip.text}
    </div>,
    document.body,
  );
}
