import { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Check, ChevronDown, Search } from "lucide-react";
import { useI18n } from "../i18n";

export interface SelectOption {
  value: string;
  label: string;
  hint?: string;
}

interface Props {
  value: string;
  options: SelectOption[];
  onChange: (value: string) => void;
  disabled?: boolean;
  mono?: boolean;
  searchable?: boolean;
  placeholder?: string;
  title?: string;
  style?: React.CSSProperties;
  className?: string;
  menuMinWidth?: number;
}

export function PgsSelect({
  value,
  options,
  onChange,
  disabled = false,
  mono = false,
  searchable,
  placeholder,
  title,
  style,
  className = "",
  menuMinWidth,
}: Props) {
  const { tr } = useI18n();
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [coords, setCoords] = useState<{
    left: number;
    top: number;
    width: number;
    maxHeight: number;
  }>({ left: 0, top: 0, width: 180, maxHeight: 260 });

  const btnRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);
  const searchRef = useRef<HTMLInputElement>(null);

  const selected = options.find((o) => o.value === value);
  const showSearch = searchable ?? options.length >= 10;

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return options;
    return options.filter(
      (o) =>
        o.label.toLowerCase().includes(q) ||
        (o.hint?.toLowerCase().includes(q) ?? false) ||
        o.value.toLowerCase().includes(q),
    );
  }, [options, query]);

  useLayoutEffect(() => {
    if (!open || !btnRef.current) return;
    const r = btnRef.current.getBoundingClientRect();
    const width = Math.max(r.width, menuMinWidth ?? 0);
    const left = Math.max(8, Math.min(r.left, window.innerWidth - width - 12));
    const spaceBelow = window.innerHeight - r.bottom - 12;
    const spaceAbove = r.top - 12;
    const estH = Math.min(280, options.length * 34 + (showSearch ? 46 : 12));

    if (spaceBelow >= Math.min(estH, 180) || spaceBelow >= spaceAbove) {
      setCoords({
        left,
        top: r.bottom + 5,
        width,
        maxHeight: Math.max(120, Math.min(280, spaceBelow)),
      });
    } else {
      const mh = Math.max(120, Math.min(280, spaceAbove));
      const h = Math.min(estH, mh);
      setCoords({
        left,
        top: Math.max(8, r.top - h - 5),
        width,
        maxHeight: mh,
      });
    }
  }, [open, options.length, showSearch, menuMinWidth]);

  useEffect(() => {
    if (!open) return;
    setQuery("");
    const timer = window.setTimeout(() => {
      if (showSearch) searchRef.current?.focus();
    }, 10);

    const onPointerDown = (e: PointerEvent) => {
      const target = e.target as Node;
      if (btnRef.current?.contains(target) || menuRef.current?.contains(target)) return;
      setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        e.stopPropagation();
        setOpen(false);
        btnRef.current?.focus();
      }
    };
    const onScrollOrResize = (e: Event) => {
      if (menuRef.current?.contains(e.target as Node)) return;
      setOpen(false);
    };

    window.addEventListener("pointerdown", onPointerDown, true);
    window.addEventListener("keydown", onKey, true);
    window.addEventListener("scroll", onScrollOrResize, true);
    window.addEventListener("resize", onScrollOrResize);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener("pointerdown", onPointerDown, true);
      window.removeEventListener("keydown", onKey, true);
      window.removeEventListener("scroll", onScrollOrResize, true);
      window.removeEventListener("resize", onScrollOrResize);
    };
  }, [open, showSearch]);

  return (
    <>
      <button
        ref={btnRef}
        type="button"
        disabled={disabled}
        title={title}
        onClick={() => !disabled && setOpen((v) => !v)}
        className={`pgs-select-trigger ${open ? "open" : ""} ${mono ? "pgs-mono" : ""} ${className}`}
        style={style}
        aria-haspopup="listbox"
        aria-expanded={open}
      >
        <span className="pgs-select-trigger-label">
          {selected ? selected.label : placeholder ?? tr("Seleccionar...", "Select...")}
        </span>
        <ChevronDown
          size={14}
          className="pgs-select-caret"
          style={{ transform: open ? "rotate(180deg)" : undefined }}
        />
      </button>

      {open &&
        createPortal(
          <div
            ref={menuRef}
            className="pgs-select-menu"
            role="listbox"
            style={{
              left: coords.left,
              top: coords.top,
              width: coords.width,
              maxHeight: coords.maxHeight,
            }}
          >
            {showSearch && (
              <div className="pgs-select-search-wrap">
                <Search size={13} className="pgs-select-search-icon" />
                <input
                  ref={searchRef}
                  className="pgs-select-search"
                  placeholder={tr("Buscar...", "Search...")}
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  onKeyDown={(e) => {
                    if (e.key === "Enter" && filtered.length > 0) {
                      e.preventDefault();
                      onChange(filtered[0].value);
                      setOpen(false);
                    }
                  }}
                />
              </div>
            )}
            <div className="pgs-select-list">
              {filtered.length === 0 ? (
                <div className="pgs-select-empty">{tr("Sin coincidencias", "No matches")}</div>
              ) : (
                filtered.map((opt) => {
                  const isSelected = opt.value === value;
                  return (
                    <button
                      key={opt.value}
                      type="button"
                      role="option"
                      aria-selected={isSelected}
                      className={`pgs-select-option ${isSelected ? "selected" : ""} ${mono ? "pgs-mono" : ""}`}
                      onClick={() => {
                        onChange(opt.value);
                        setOpen(false);
                      }}
                    >
                      <span className="pgs-select-option-text">{opt.label}</span>
                      {opt.hint && <span className="pgs-select-option-hint pgs-mono">{opt.hint}</span>}
                      {isSelected && <Check size={14} className="pgs-select-check" />}
                    </button>
                  );
                })
              )}
            </div>
          </div>,
          document.body,
        )}
    </>
  );
}
