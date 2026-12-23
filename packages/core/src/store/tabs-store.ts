import { create } from 'zustand';

export interface WorkspaceTab {
  path: string;
  title: string;
  affix?: boolean;
  /** 递增该键触发当前标签页视图刷新 */
  refreshKey: number;
}

export interface TabsState {
  tabs: WorkspaceTab[];
  activePath: string;
  openTab: (tab: { path: string; title: string; affix?: boolean }) => void;
  closeTab: (path: string) => string | null;
  closeOtherTabs: (path: string) => void;
  closeAllClosableTabs: () => string | null;
  refreshTab: (path: string) => void;
  reset: () => void;
}

export const useTabsStore = create<TabsState>((set, get) => ({
  tabs: [],
  activePath: '',

  openTab({ path, title, affix }) {
    set((state) => {
      const exists = state.tabs.find((t) => t.path === path);
      if (exists) {
        return {
          activePath: path,
          tabs: state.tabs.map((t) => (t.path === path ? { ...t, title } : t)),
        };
      }
      return {
        activePath: path,
        tabs: [...state.tabs, { path, title, affix, refreshKey: 0 }],
      };
    });
  },

  closeTab(path) {
    const { tabs, activePath } = get();
    const target = tabs.find((t) => t.path === path);
    if (!target || target.affix) {
      return activePath;
    }

    const idx = tabs.findIndex((t) => t.path === path);
    const nextTabs = tabs.filter((t) => t.path !== path);
    let nextActive = activePath;

    if (activePath === path) {
      const fallback = nextTabs[idx] ?? nextTabs[idx - 1] ?? nextTabs[0];
      nextActive = fallback?.path ?? '';
    }

    set({ tabs: nextTabs, activePath: nextActive });
    return nextActive || null;
  },

  closeOtherTabs(path) {
    set((state) => ({
      tabs: state.tabs.filter((t) => t.affix || t.path === path),
      activePath: path,
    }));
  },

  closeAllClosableTabs() {
    const remaining = get().tabs.filter((t) => t.affix);
    const nextActive = remaining[0]?.path ?? '';
    set({ tabs: remaining, activePath: nextActive });
    return nextActive || null;
  },

  refreshTab(path) {
    set((state) => ({
      tabs: state.tabs.map((t) => (t.path === path ? { ...t, refreshKey: t.refreshKey + 1 } : t)),
    }));
  },

  reset() {
    set({ tabs: [], activePath: '' });
  },
}));
