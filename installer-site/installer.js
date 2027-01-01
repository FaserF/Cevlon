/* Installer PWA - Main JavaScript */
const REPO_URL = 'https://github.com/FaserF/Cevlon';
const INSTALLER_BASE_URL = 'https://faserf.github.io/Cevlon/installer';
const THEME_CYCLE = ['auto', 'dark', 'light'];

const I18N = {
  en: {
    pageTitle: 'Cevlon Installer',
    subtitle: 'Install Cevlon on your device',
    selectMode: 'Select Install Mode',
    targets: 'Installation Targets',
    copyCommand: 'Copy Command',
    copyInstructions: 'Copy Instructions',
    download: 'Download',
    themeLabel: 'Theme',
    copiedPrefix: 'Copied: ',
    copyFailed: 'Copy failed — please copy manually',
    navOverview: 'Overview',
    navDemo: 'Demo',
    navInstaller: 'Installer',
    navDocs: 'Docs',
    dockHome: 'Home',
    modeDesktop: 'Desktop Linux',
    modeTv: 'TV OS (Couch Mode)',
    modeMobile: 'Mobile',
    modeWeb: 'Web',
    navAria: 'Main navigation',
    dockAria: 'Mobile navigation',
    langMenuAria: 'Available languages',
    langLabelPrefix: 'Language: ',
    cardImacTitle: 'iMac12,2 + OpenCore Dual-Boot (macOS)',
    cardImacDesc: 'Safe copy-paste Terminal command & downloadable .command wrapper invoking macos-opencore-dualboot.sh',
    cardPcTitle: 'Universal x86_64 PC Image',
    cardPcDesc: 'Direct release download + rpi-imager:// custom OS JSON button + BalenaEtcher instructions',
    cardDebianTitle: 'Existing Debian/Ubuntu Linux',
    cardDebianDesc: 'Mode-aware 1-line curl | sudo bash command + direct .deb download links',
    cardHaTitle: 'Home Assistant OS (cevlon Add-on)',
    cardHaDesc: 'HA Add-on repo install instructions (slug: cevlon) + Windows .exe link + Nintendo Switch (.nro/.nsp, Major/On-Demand) + LAN :8765 Companion Remote quick-connect',
    footerTagline: 'Cevlon · Open-source Mini-OS Control Center',
    footerRepo: 'GitHub Repository',
    footerDesignSystem: 'Design System',
    footerAiNotice: 'Built with AI-assisted development tools under human review.',
  },
  de: {
    pageTitle: 'Cevlon Installer',
    subtitle: 'Cevlon auf deinem Gerät installieren',
    selectMode: 'Installationsmodus wählen',
    targets: 'Installationsziele',
    copyCommand: 'Befehl kopieren',
    copyInstructions: 'Anleitung kopieren',
    download: 'Herunterladen',
    themeLabel: 'Design',
    copiedPrefix: 'Kopiert: ',
    copyFailed: 'Kopieren fehlgeschlagen — bitte manuell kopieren',
    navOverview: 'Übersicht',
    navDemo: 'Demo',
    navInstaller: 'Installer',
    navDocs: 'Doku',
    dockHome: 'Start',
    modeDesktop: 'Desktop-Linux',
    modeTv: 'TV-OS (Couch-Modus)',
    modeMobile: 'Mobil',
    modeWeb: 'Web',
    navAria: 'Hauptnavigation',
    dockAria: 'Mobile Navigation',
    langMenuAria: 'Verfügbare Sprachen',
    langLabelPrefix: 'Sprache: ',
    cardImacTitle: 'iMac12,2 + OpenCore Dual-Boot (macOS)',
    cardImacDesc: 'Sicherer Terminal-Befehl & herunterladbarer .command-Wrapper für macos-opencore-dualboot.sh',
    cardPcTitle: 'Universelles x86_64-PC-Image',
    cardPcDesc: 'Direkter Release-Download + rpi-imager:// Custom-OS-JSON + BalenaEtcher-Anleitung',
    cardDebianTitle: 'Vorhandenes Debian/Ubuntu Linux',
    cardDebianDesc: 'Modus-abhängiger 1-Zeilen-Befehl (curl | sudo bash) + direkte .deb-Download-Links',
    cardHaTitle: 'Home Assistant OS (cevlon Add-on)',
    cardHaDesc: 'HA-Add-on-Installationsanleitung (Slug: cevlon) + Windows-.exe-Link + Nintendo Switch (.nro/.nsp) + LAN :8765 Companion Remote',
    footerTagline: 'Cevlon · Open-Source Mini-OS Kontrollzentrum',
    footerRepo: 'GitHub-Repository',
    footerDesignSystem: 'Design-System',
    footerAiNotice: 'Erstellt mit KI-gestützten Entwicklungswerkzeugen unter menschlicher Prüfung.',
  },
};

let currentLang = 'en';

document.addEventListener('DOMContentLoaded', () => {
  const installContainer = document.querySelector('.install-container');
  if (!installContainer) return;

  const storedMode = localStorage.getItem('uiMode');
  const initialMode = storedMode || 'desktop';
  setUiMode(initialMode);

  document.querySelectorAll('.mode-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      const mode = btn.dataset.mode || 'auto';
      setUiMode(mode);
      localStorage.setItem('uiMode', mode);
    });
  });

  document.querySelectorAll('.copy-command').forEach((btn) => {
    btn.addEventListener('click', async () => {
      const target = btn.dataset.command;
      const command = getCommandForTarget(target);
      if (!command) {
        triggerDownload(target);
        return;
      }
      const ok = await copyToClipboard(command);
      const t = I18N[currentLang] || I18N.en;
      if (ok) {
        const preview = command.length > 64 ? `${command.slice(0, 64)}...` : command;
        showToast(`${t.copiedPrefix}${preview}`);
      } else {
        showToast(t.copyFailed);
      }
    });
  });

  document.querySelectorAll('.download-btn').forEach((btn) => {
    btn.addEventListener('click', () => {
      triggerDownload(btn.dataset.download);
    });
  });

  initThemeToggle();
  initLanguageSwitcher();
  setupDpadFocus();
  registerServiceWorker();
});

function setUiMode(mode) {
  const normalized = ['desktop', 'tv', 'mobile', 'web', 'auto'].includes(mode) ? mode : 'auto';
  const installContainer = document.querySelector('.install-container');
  if (!installContainer) return;

  document.documentElement.dataset.uiMode = normalized;
  installContainer.dataset.uiMode = normalized;
  document.documentElement.style.setProperty('--faserf-tap-min', normalized === 'tv' ? '48px' : '44px');

  document.querySelectorAll('.mode-btn').forEach((btn) => {
    btn.setAttribute('aria-pressed', btn.dataset.mode === normalized ? 'true' : 'false');
  });
}

function initThemeToggle() {
  const toggleBtn = document.getElementById('faserf-theme-toggle');
  const applyTheme = (theme) => {
    const valid = THEME_CYCLE.includes(theme) ? theme : 'auto';
    document.documentElement.dataset.faserfTheme = valid;
    if (toggleBtn) {
      const label = (I18N[currentLang] || I18N.en).themeLabel;
      const nice = valid.charAt(0).toUpperCase() + valid.slice(1);
      toggleBtn.textContent = `${label}: ${nice}`;
      toggleBtn.setAttribute('aria-label', `${label}: ${nice}`);
    }
  };

  applyTheme(localStorage.getItem('faserf-theme') || localStorage.getItem('faserfTheme') || 'auto');

  if (!toggleBtn) return;
  toggleBtn.addEventListener('click', () => {
    const cur = document.documentElement.dataset.faserfTheme || 'auto';
    const next = THEME_CYCLE[(THEME_CYCLE.indexOf(cur) + 1) % THEME_CYCLE.length];
    localStorage.setItem('faserf-theme', next);
    applyTheme(next);
  });
}

function initLanguageSwitcher() {
  const trigger = document.getElementById('faserf-lang-trigger');
  const menu = document.getElementById('faserf-lang-menu');
  const currentLabel = document.getElementById('faserf-lang-current');

  const applyLang = (lang) => {
    currentLang = lang === 'de' ? 'de' : 'en';
    const t = I18N[currentLang];
    document.documentElement.lang = currentLang;
    document.title = t.pageTitle;
    if (currentLabel) currentLabel.textContent = currentLang.toUpperCase();
    if (trigger) trigger.setAttribute('aria-label', `${t.langLabelPrefix}${currentLang.toUpperCase()}`);
    if (menu) menu.setAttribute('aria-label', t.langMenuAria);

    const desktopNav = document.querySelector('.faserf-desktop-nav');
    if (desktopNav) desktopNav.setAttribute('aria-label', t.navAria);
    const bottomDock = document.querySelector('.faserf-bottom-dock');
    if (bottomDock) bottomDock.setAttribute('aria-label', t.dockAria);

    const setText = (sel, text) => {
      const el = document.querySelector(sel);
      if (el) el.textContent = text;
    };
    setText('.install-header h1', t.pageTitle);
    setText('.install-header p', t.subtitle);
    setText('.mode-toggle h2', t.selectMode);
    setText('.install-targets h2', t.targets);
    setText('.mode-btn[data-mode="desktop"]', t.modeDesktop);
    setText('.mode-btn[data-mode="tv"]', t.modeTv);
    setText('.mode-btn[data-mode="mobile"]', t.modeMobile);
    setText('.mode-btn[data-mode="web"]', t.modeWeb);
    setText('.target-card[data-target="imac"] h3', t.cardImacTitle);
    setText('.target-card[data-target="imac"] p', t.cardImacDesc);
    setText('.target-card[data-target="pc"] h3', t.cardPcTitle);
    setText('.target-card[data-target="pc"] p', t.cardPcDesc);
    setText('.target-card[data-target="debian"] h3', t.cardDebianTitle);
    setText('.target-card[data-target="debian"] p', t.cardDebianDesc);
    setText('.target-card[data-target="ha"] h3', t.cardHaTitle);
    setText('.target-card[data-target="ha"] p', t.cardHaDesc);
    setText('.install-footer > p:first-child', t.footerTagline);
    setText('[data-faserf-footer-repo]', t.footerRepo);
    setText('.install-footer a[href$="/repo-template"]', t.footerDesignSystem);
    setText('[data-faserf-ai-notice]', t.footerAiNotice);
    setText('.download-btn[data-download="pc"]', t.download);
    document.querySelectorAll('.copy-command').forEach((btn) => {
      btn.textContent = btn.dataset.command === 'ha' ? t.copyInstructions : t.copyCommand;
    });

    const navLinks = document.querySelectorAll('.faserf-navbar__link');
    const navLabels = [t.navOverview, t.navDemo, t.navInstaller, t.navDocs];
    navLinks.forEach((a, i) => {
      if (navLabels[i]) a.textContent = navLabels[i];
    });
    const dockLinks = document.querySelectorAll('.faserf-bottom-dock__item');
    const dockLabels = [t.dockHome, t.navDemo, t.navInstaller, t.navDocs];
    dockLinks.forEach((a, i) => {
      if (dockLabels[i]) a.textContent = dockLabels[i];
    });

    const toggleBtn = document.getElementById('faserf-theme-toggle');
    if (toggleBtn) {
      const curTheme = document.documentElement.dataset.faserfTheme || 'auto';
      const nice = curTheme.charAt(0).toUpperCase() + curTheme.slice(1);
      toggleBtn.textContent = `${t.themeLabel}: ${nice}`;
      toggleBtn.setAttribute('aria-label', `${t.themeLabel}: ${nice}`);
    }
  };

  if (trigger && menu) {
    menu.addEventListener('toggle', (e) => {
      const isOpen = e.newState === 'open';
      trigger.setAttribute('aria-expanded', isOpen ? 'true' : 'false');
    });
    // Fallback for browsers without Popover API
    if (!('showPopover' in menu)) {
      trigger.addEventListener('click', () => {
        const isOpen = menu.classList.toggle('is-open');
        trigger.setAttribute('aria-expanded', isOpen ? 'true' : 'false');
      });
    }
  }

  document.querySelectorAll('[data-set-lang="en"], [data-set-lang="de"]').forEach((item) => {
    item.addEventListener('click', () => {
      const lang = item.dataset.setLang;
      localStorage.setItem('faserfLang', lang);
      applyLang(lang);
      if (menu && typeof menu.hidePopover === 'function') {
        try {
          menu.hidePopover();
        } catch {
          // Ignore when popover is already closed
        }
      } else if (menu) {
        menu.classList.remove('is-open');
        if (trigger) trigger.setAttribute('aria-expanded', 'false');
      }
    });
  });

  applyLang(localStorage.getItem('faserfLang') || 'en');
}

function setupDpadFocus() {
  document.addEventListener('keydown', (e) => {
    const mode = document.documentElement.dataset.uiMode || 'desktop';
    if (mode !== 'tv') return;
    if (!['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(e.key)) return;
    const tag = (document.activeElement?.tagName || '').toLowerCase();
    if (['input', 'textarea', 'select'].includes(tag)) return;
    if (document.querySelector('#faserf-lang-menu:popover-open, #faserf-lang-menu.is-open')) return;

    const focusables = Array.from(
      document.querySelectorAll('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'),
    ).filter((el) => el.offsetParent !== null);
    if (focusables.length === 0) return;

    e.preventDefault();
    const cur = focusables.indexOf(document.activeElement);
    const delta = e.key === 'ArrowUp' || e.key === 'ArrowLeft' ? -1 : 1;
    const next = cur === -1 ? 0 : Math.min(focusables.length - 1, Math.max(0, cur + delta));
    focusables[next].focus();
  });
}

async function copyToClipboard(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    const textarea = document.createElement('textarea');
    textarea.value = text;
    textarea.style.position = 'fixed';
    textarea.style.opacity = '0';
    document.body.appendChild(textarea);
    textarea.select();
    let ok = false;
    try {
      ok = document.execCommand('copy');
    } catch {
      ok = false;
    }
    document.body.removeChild(textarea);
    return ok;
  }
}

function showToast(message) {
  const existingToast = document.querySelector('.toast');
  if (existingToast) existingToast.remove();

  const toast = document.createElement('div');
  toast.className = 'toast';
  toast.setAttribute('role', 'status');
  toast.setAttribute('aria-live', 'polite');
  toast.textContent = message;
  document.body.appendChild(toast);

  setTimeout(() => {
    if (toast.parentNode) toast.parentNode.removeChild(toast);
  }, 3000);
}

function getCommandForTarget(target) {
  switch (target) {
    case 'imac':
      return `curl -fsSL ${INSTALLER_BASE_URL}/macos-opencore-dualboot.sh -o macos-opencore-dualboot.sh && bash macos-opencore-dualboot.sh --dry-run`;
    case 'debian': {
      const mode = document.documentElement.dataset.uiMode || 'desktop';
      const flag = mode === 'tv' ? '--hdmi-only' : mode === 'mobile' ? '--mobile' : mode === 'web' ? '--web-only' : '--desktop';
      return `curl -fsSL ${INSTALLER_BASE_URL}/install-linux.sh | sudo bash -s -- ${flag}`;
    }
    case 'ha':
      return `Home Assistant Add-on repo: ${REPO_URL} (slug: cevlon) | Windows: ${REPO_URL}/releases/latest/download/cevlon-windows-x64.exe | Companion Remote: LAN :8765`;
    case 'pc':
      return null;
    default:
      return '';
  }
}

function triggerDownload(target) {
  switch (target) {
    case 'pc':
      window.location.href = `${REPO_URL}/releases/latest`; // @allow-window-location
      break;
    case 'ha':
      copyToClipboard(getCommandForTarget('ha')).then((ok) => {
        const t = I18N[currentLang] || I18N.en;
        showToast(ok ? `${t.copiedPrefix}${REPO_URL} (slug: cevlon)` : t.copyFailed);
      });
      break;
    default:
      break;
  }
}

function registerServiceWorker() {
  if (!('serviceWorker' in navigator)) return;
  navigator.serviceWorker.register('./sw.js').catch(() => {
    // Service worker registration is best-effort (e.g. skipped over file://).
  });
}
