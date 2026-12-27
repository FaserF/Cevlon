import { useEffect, useState } from 'react';
import { useLocalStorage } from '../hooks/useLocalStorage';

/**
 * Adaptive UI Mode Manager
 * Handles reading, resolving, and applying UI mode preferences
 * for TV, mobile, desktop, and web environments.
 */

export type AdaptiveUiMode = 'auto' | 'mobile' | 'desktop' | 'tv';

export const readStoredUiMode = (): AdaptiveUiMode => {
  // Check localStorage first
  const storedMode = localStorage.getItem('uiMode');
  if (storedMode) {
    return storedMode as AdaptiveUiMode;
  }

  // Fallback to sessionStorage
  const storedSessionMode = sessionStorage.getItem('uiMode');
  if (storedSessionMode) {
    return storedSessionMode as AdaptiveUiMode;
  }

  // Default to 'auto'
  return 'auto';
};

export const resolveUiMode = (): AdaptiveUiMode => {
  const storedMode = readStoredUiMode();
  if (storedMode !== 'auto') return storedMode;

  // Detect environment
  const isMobile = typeof window !== 'undefined' && /mobile/i.test(window.navigator.userAgent);
  const isTv = typeof window !== 'undefined' && /tv/i.test(window.navigator.userAgent) || 
               typeof window !== 'undefined' && window.matchMedia('(max-width: 1024px) and (height: 720px)').matches;

  // TV mode: large focus targets, 10-ft interaction
  if (isTv) return 'tv';

  // Mobile mode: touch-friendly UI
  if (isMobile) return 'mobile';

  // Desktop mode: default
  return 'desktop';
};

export const applyUiMode = (mode: AdaptiveUiMode) => {
  if (typeof document === 'undefined') return;

  // Apply mode-specific styles
  document.documentElement.dataset.uiMode = mode;
  
  // Set minimum tap target size based on mode
  const tapMinSizes = {
    auto: '44px',
    mobile: '44px',
    desktop: '44px',
    tv: '48px' // Larger for TV 10-ft interaction
  };

  document.documentElement.style.setProperty('--faserf-tap-min', tapMinSizes[mode] || '44px');

  // Apply contrast and focus styles
  if (mode === 'tv') {
    document.documentElement.style.setProperty('--faserf-focus-ring', '3px solid var(--faserf-accent)');
    document.documentElement.style.setProperty('--faserf-focus-offset', '2px');
  } else {
    document.documentElement.style.removeProperty('--faserf-focus-ring');
    document.documentElement.style.removeProperty('--faserf-focus-offset');
  }
};

/**
 * Custom hook for managing UI mode
 */
export const useUiMode = () => {
  const [uiMode, setUiMode] = useState<AdaptiveUiMode>(() => readStoredUiMode());
  const [storedMode, setStoredMode] = useLocalStorage<AdaptiveUiMode>('uiMode', 'auto');

  useEffect(() => {
    // Update localStorage and apply mode
    setStoredMode(uiMode);
    applyUiMode(uiMode);
  }, [uiMode, setStoredMode]);

  const setMode = (mode: AdaptiveUiMode) => {
    setUiMode(mode);
  };

  return { uiMode, setMode };
};

/**
 * Initialize UI mode on app load
 */
export const initializeUiMode = () => {
  const mode = resolveUiMode();
  applyUiMode(mode);
  localStorage.setItem('uiMode', mode);
}