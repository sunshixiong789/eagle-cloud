import { create } from 'zustand';

export type ThemePreference = 'system' | 'light' | 'dark';
export type ResolvedTheme = 'light' | 'dark';
export type ThemeDensity = 'comfortable' | 'compact';

const STORAGE_KEY = 'color-scheme';
const DENSITY_STORAGE_KEY = 'eagle.density';

function getSystemTheme(): ResolvedTheme {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return 'light';
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

function readStoredPreference(): ThemePreference {
  if (typeof localStorage === 'undefined') {
    return 'system';
  }
  try {
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved === 'light' || saved === 'dark') {
      return saved;
    }
  } catch {
    // ignore storage errors
  }
  return 'system';
}

function readStoredDensity(): ThemeDensity {
  if (typeof localStorage === 'undefined') {
    return 'comfortable';
  }
  try {
    const saved = localStorage.getItem(DENSITY_STORAGE_KEY);
    if (saved === 'compact' || saved === 'comfortable') {
      return saved;
    }
  } catch {
    // ignore storage errors
  }
  return 'comfortable';
}

function applyThemeToDocument(preference: ThemePreference): void {
  if (typeof document === 'undefined') {
    return;
  }
  const metaContent = preference === 'system' ? 'light dark' : preference;
  let meta = document.querySelector<HTMLMetaElement>('meta[name="color-scheme"]');
  if (!meta) {
    meta = document.createElement('meta');
    meta.name = 'color-scheme';
    document.head.appendChild(meta);
  }
  meta.content = metaContent;
}

function applyDensityToDocument(density: ThemeDensity): void {
  if (typeof document === 'undefined') {
    return;
  }
  document.documentElement.dataset.density = density;
}

export interface ThemeState {
  preference: ThemePreference;
  resolved: ResolvedTheme;
  density: ThemeDensity;
  setPreference: (preference: ThemePreference) => void;
  setDensity: (density: ThemeDensity) => void;
  syncFromSystemOrStorage: () => void;
}

const initialPref = readStoredPreference();
const initialResolved: ResolvedTheme = initialPref === 'system' ? getSystemTheme() : initialPref;
const initialDensity = readStoredDensity();

export const useThemeStore = create<ThemeState>((set) => ({
  preference: initialPref,
  resolved: initialResolved,
  density: initialDensity,

  setPreference(preference) {
    if (typeof localStorage !== 'undefined') {
      try {
        if (preference === 'system') {
          localStorage.removeItem(STORAGE_KEY);
        } else {
          localStorage.setItem(STORAGE_KEY, preference);
        }
      } catch {
        // ignore storage errors
      }
    }
    applyThemeToDocument(preference);
    const resolved = preference === 'system' ? getSystemTheme() : preference;
    set({ preference, resolved });
  },

  setDensity(density) {
    if (typeof localStorage !== 'undefined') {
      try {
        localStorage.setItem(DENSITY_STORAGE_KEY, density);
      } catch {
        // ignore storage errors
      }
    }
    applyDensityToDocument(density);
    set({ density });
  },

  syncFromSystemOrStorage() {
    const preference = readStoredPreference();
    const density = readStoredDensity();
    applyThemeToDocument(preference);
    applyDensityToDocument(density);
    const resolved = preference === 'system' ? getSystemTheme() : preference;
    set({ preference, resolved, density });
  },
}));
