/* Installer PWA - Main JavaScript */
document.addEventListener('DOMContentLoaded', () => {
  const installContainer = document.querySelector('.install-container');
  if (!installContainer) return;

  // Set initial UI mode from stored preference or 'auto'
  let currentMode = 'auto';
  const storedMode = localStorage.getItem('uiMode');
  if (storedMode) {
    currentMode = storedMode;
    installContainer.dataset.uiMode = currentMode;
  }

  // Apply UI mode (TV mode gets special styling)
  applyUiMode(currentMode);

  // Mode toggle buttons
  const modeButtons = document.querySelectorAll('.mode-btn');
  modeButtons.forEach(btn => {
    btn.addEventListener('click', () => {
      const mode = btn.dataset.mode;
      setUiMode(mode);
      localStorage.setItem('uiMode', mode);
    });
  });

  // Copy command functionality
  const copyButtons = document.querySelectorAll('.copy-command');
  copyButtons.forEach(btn => {
    btn.addEventListener('click', async () => {
      const command = btn.dataset.command;
      await copyToClipboard(getCommandForTarget(command));
      showToast(`Command copied: ${getCommandForTarget(command).substring(0, 50)}...`);
    });
  });

  // Download button functionality
  const downloadButtons = document.querySelectorAll('.download-btn');
  downloadButtons.forEach(btn => {
    btn.addEventListener('click', () => {
      const target = btn.dataset.download;
      triggerDownload(target);
    });
  });

  // Focus helper for TV/D-pad navigation
  setupDpadFocus();

  // Initialize target cards
  initTargetCards();
});

/**
 * Set the UI mode and apply corresponding styles
 */
function setUiMode(mode) {
  const installContainer = document.querySelector('.install-container');
  if (!installContainer) return;

  // Remove all mode classes
  ['mobile', 'desktop', 'tv', 'web'].forEach(m => {
    installContainer.dataset.uiMode = m === 'auto' ? '' : m;
  });

  // Set the new mode
  installContainer.dataset.uiMode = mode;
  
  // Apply mode-specific styling
  applyUiMode(mode);
}

/**
 * Apply UI mode styles
 */
function applyUiMode(mode) {
  const installContainer = document.querySelector('.install-container');
  if (!installContainer) return;

  // Remove all mode classes
  ['mobile', 'desktop', 'tv', 'web'].forEach(m => {
    installContainer.dataset.uiMode = m === 'auto' ? '' : m;
  });

  // Apply the selected mode
  if (mode === 'tv') {
    // TV mode: larger focus rings, 10-ft scaling, high contrast
    installContainer.dataset.uiMode = 'tv';
    // Ensure minimum tap target size for TV
    document.documentElement.style.setProperty('--faserf-tap-min', '48px');
  } else if (mode === 'desktop') {
    installContainer.dataset.uiMode = 'desktop';
    document.documentElement.style.setProperty('--faserf-tap-min', '44px');
  } else if (mode === 'mobile') {
    installContainer.dataset.uiMode = 'mobile';
    document.documentElement.style.setProperty('--faserf-tap-min', '44px');
  } else {
    // auto mode
    installContainer.dataset.uiMode = 'auto';
    document.documentElement.style.setProperty('--faserf-tap-min', '44px');
  }
}

/**
 * Setup D-pad/Arrow key focus helper for 10-ft TV Couch Mode
 */
function setupDpadFocus() {
  if (document.body.dataset.uiMode !== 'tv' && document.body.dataset.uiMode !== 'auto') return;

  const focusableElements = document.querySelectorAll(
    'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
  );

  let currentIndex = 0;

  // Handle Arrow key navigation
  document.addEventListener('keydown', (e) => {
    if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return;

    e.preventDefault();
    
    // Cycle through focusable elements
    focusableElements[currentIndex].blur();
    
    switch(e.key) {
      case 'ArrowUp':
        currentIndex = Math.max(0, currentIndex - 1);
        break;
      case 'ArrowDown':
        currentIndex = Math.min(focusableElements.length - 1, currentIndex + 1);
        break;
      case 'ArrowLeft':
        currentIndex = Math.max(0, currentIndex - 1);
        break;
      case 'ArrowRight':
        currentIndex = Math.min(focusableElements.length - 1, currentIndex + 1);
        break;
    }
    
    focusableElements[currentIndex].focus();
  });
}

/**
 * Initialize target cards with proper event listeners
 */
function initTargetCards() {
  const targetCards = document.querySelectorAll('.target-card');
  
  targetCards.forEach(card => {
    card.addEventListener('click', (e) => {
      // Don't trigger if clicking on buttons inside
      if (e.target.tagName === 'BUTTON' || e.target.classList.contains('copy-command') || e.target.classList.contains('download-btn')) {
        return;
      }
    });
  });
}

/**
 * Copy text to clipboard
 */
async function copyToClipboard(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch (err) {
    // Fallback for older browsers
    const textarea = document.createElement('textarea');
    textarea.value = text;
    document.body.appendChild(textarea);
    textarea.select();
    try {
      document.execCommand('copy');
    } catch (err2) {
      document.body.removeChild(textarea);
      return false;
    }
    document.body.removeChild(textarea);
    return true;
  }
}

/**
 * Show a toast notification
 */
function showToast(message) {
  // Remove existing toast if any
  const existingToast = document.querySelector('.toast');
  if (existingToast) existingToast.remove();

  const toast = document.createElement('div');
  toast.className = 'toast';
  toast.textContent = message;
  toast.style.position = 'fixed';
  toast.style.bottom = '2rem';
  toast.style.left = '50%';
  toast.style.transform = 'translateX(-50%)';
  toast.style.background = 'var(--faserf-accent)';
  toast.style.color = 'white';
  toast.style.padding = '0.75rem 1.5rem';
  toast.style.borderRadius = 'var(--faserf-radius-card-inner)';
  toast.style.zIndex = '9999';
  toast.style.boxShadow = '0 4px 12px rgba(0,0,0,0.15)';

  document.body.appendChild(toast);

  // Auto-remove after 3 seconds
  setTimeout(() => {
    if (toast.parentNode) toast.parentNode.removeChild(toast);
  }, 3000);
}

/**
 * Get the command for a specific install target
 */
function getCommandForTarget(target) {
  switch (target) {
    case 'imac':
      return 'curl -sSL https://raw.githubusercontent.com/FaserF/cevlon/main/scripts/install-imac-oc.sh | bash';
    case 'debian':
      return 'curl -sSL https://raw.githubusercontent.com/FaserF/cevlon/main/scripts/install-debian.sh | sudo bash';
    case 'pc':
      return null; // Just triggers download
    case 'ha':
      return null; // Just shows instructions
    default:
      return '';
  }
}

/**
 * Trigger download for a specific target
 */
function triggerDownload(target) {
  switch (target) {
    case 'pc':
      // Download x86_64 PC image
      window.location.href = 'https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon-x86_64.img.zst'; // @allow-window-location
      break;
    case 'ha':
      // Show HA Add-on instructions
      alert('Home Assistant Add-on: Install from HACS or via Supervisor UI with slug: cevlon\n\nWindows .exe: https://github.com/FaserF/cevlon/releases/download/v0.8.9/cevlon-windows-x64.exe\n\nNintendo Switch (.nro/.nsp): Major/On-Demand only\n\nCompanion Remote: Connect to LAN :8765\n\nrpi-imager:// custom OS JSON button available above'); // @allow-native-dialog
      break;
    default:
      break;
  }
}