import { useState } from "react";
import { Plus, X } from "lucide-react";
import { useI18n } from "../i18n";

export interface TabStripItem {
  id: string;
  title: string;
  badge?: string;
}

interface Props {
  items: TabStripItem[];
  activeId: string;
  onSelect: (id: string) => void;
  onClose: (id: string) => void;
  onRename: (id: string, title: string) => void;
  onAdd?: () => void;
  addTitle?: string;
  extraAction?: React.ReactNode;
}

export function TabStrip({
  items,
  activeId,
  onSelect,
  onClose,
  onRename,
  onAdd,
  addTitle,
  extraAction,
}: Props) {
  const { tr } = useI18n();
  const resolvedAddTitle = addTitle ?? tr("Nueva pestaña", "New tab");
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [draftTitle, setDraftTitle] = useState("");

  const commitRename = () => {
    if (renamingId && draftTitle.trim()) {
      onRename(renamingId, draftTitle.trim());
    }
    setRenamingId(null);
  };

  return (
    <div className="tabstrip" role="tablist">
      {items.map((item) => {
        const active = item.id === activeId;
        const isRenaming = renamingId === item.id;
        return (
          <div
            key={item.id}
            role="tab"
            aria-selected={active}
            className={`tabstrip-pill ${active ? "active" : ""}`}
            onClick={() => {
              if (!isRenaming) onSelect(item.id);
            }}
            onDoubleClick={(e) => {
              e.stopPropagation();
              setRenamingId(item.id);
              setDraftTitle(item.title);
            }}
            title={tr("Clic para cambiar · Doble clic para renombrar", "Click to switch · Double-click to rename")}
          >
            {isRenaming ? (
              <input
                className="tabstrip-rename"
                autoFocus
                value={draftTitle}
                onChange={(e) => setDraftTitle(e.target.value)}
                onClick={(e) => e.stopPropagation()}
                onBlur={commitRename}
                onKeyDown={(e) => {
                  if (e.key === "Enter") commitRename();
                  if (e.key === "Escape") setRenamingId(null);
                }}
              />
            ) : (
              <>
                <span className="tabstrip-label">{item.title}</span>
                {item.badge && <span className="tabstrip-badge">{item.badge}</span>}
              </>
            )}
            <button
              type="button"
              className="tabstrip-close"
              onClick={(e) => {
                e.stopPropagation();
                onClose(item.id);
              }}
              aria-label={tr(`Cerrar ${item.title}`, `Close ${item.title}`)}
              title={tr("Cerrar pestaña", "Close tab")}
            >
              <X size={12} />
            </button>
          </div>
        );
      })}
      {onAdd && (
        <button
          type="button"
          className="tabstrip-add"
          onClick={onAdd}
          title={resolvedAddTitle}
          aria-label={resolvedAddTitle}
        >
          <Plus size={14} />
        </button>
      )}
      {extraAction}
    </div>
  );
}
