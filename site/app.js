const THEMES = {
  iris: {
    name: "Iris",
    desc: "Signature Cadence violet on deep slate with balanced soft geometry and standard navigation.",
    font: "Platform Sans",
    corners: "Soft",
    layout: "Standard",
    metaColor: "#0E0E13",
  },
  spotify: {
    name: "Spotify",
    desc: "Streaming dark charcoal with green accents, Outfit geometric display type, and pill controls.",
    font: "Outfit (Geometric)",
    corners: "Pill",
    layout: "Spotify",
    metaColor: "#121212",
  },
  applemusic: {
    name: "Apple Music",
    desc: "AMOLED black with crimson accents, clean sans typography, and a Cupertino-inspired player sheet.",
    font: "Clean Sans",
    corners: "Soft",
    layout: "Apple Music",
    metaColor: "#000000",
  },
  analog: {
    name: "Analog",
    desc: "Warm sienna on espresso dark, Fraunces serif display type, sharp geometry, and a spinning vinyl turntable.",
    font: "Fraunces (Serif)",
    corners: "Sharp",
    layout: "Turntable Vinyl",
    metaColor: "#171310",
  },
  studio: {
    name: "Studio",
    desc: "Electric cyan on slate black with JetBrains Mono typography and crisp hardware-inspired corners.",
    font: "JetBrains Mono",
    corners: "Sharp",
    layout: "Standard",
    metaColor: "#0A0D10",
  },
  nocturne: {
    name: "Nocturne",
    desc: "Warm brass on deep obsidian pairing Fraunces serif titles with rounded pill controls.",
    font: "Fraunces (Serif)",
    corners: "Pill",
    layout: "Standard",
    metaColor: "#0F0D0A",
  },
};

const SCREENS = [
  { key: "home", title: "Home", sub: "Quick actions & recently added" },
  { key: "library", title: "Library", sub: "Live Local & Subsonic chips" },
  { key: "now-playing", title: "Now Playing", sub: "Dynamic cover palette & controls" },
  { key: "lyrics", title: "Synced Lyrics", sub: "Timestamped embedded & server LRC" },
];

const tabs = Array.from(document.querySelectorAll('.theme-tab[role="tab"]'));
const filterBtns = Array.from(document.querySelectorAll(".filter-btn[data-screen-filter]"));
const panel = document.getElementById("skin-panel");
const grid = document.querySelector(".phones-grid");
const phoneCards = Array.from(document.querySelectorAll(".phone-card[data-screen]"));
const skinNameEl = document.getElementById("skin-name");
const skinDescEl = document.getElementById("skin-desc");
const skinFontEl = document.getElementById("skin-font");
const skinCornersEl = document.getElementById("skin-corners");
const skinLayoutEl = document.getElementById("skin-layout");
const metaThemeEl = document.querySelector('meta[name="theme-color"]');

const lightbox = document.getElementById("lightbox");
const lbTitle = document.getElementById("lightbox-title");
const lbSub = document.getElementById("lightbox-sub");
const lbImg = document.getElementById("lb-img");
const lbPrev = document.getElementById("lb-prev");
const lbNext = document.getElementById("lb-next");
const lbClose = document.getElementById("lb-close");

let currentTheme = "iris";
let currentScreenIdx = 0;
let preloaded = false;
let switchTimer = null;
let supportsDisplayTransitionCache;

function assetPath(themeId, screenKey) {
  return `assets/themes/${themeId}/${screenKey}.webp`;
}

function preloadOtherThemes() {
  if (preloaded) return;
  preloaded = true;
  Object.keys(THEMES).forEach((themeId) => {
    if (themeId === currentTheme) return;
    SCREENS.forEach(({ key }) => {
      const img = new Image();
      img.decoding = "async";
      img.src = assetPath(themeId, key);
    });
  });
}

function applyTheme(themeId, { updateHash = true } = {}) {
  const spec = THEMES[themeId];
  if (!spec) return;
  currentTheme = themeId;

  document.documentElement.setAttribute("data-theme", themeId);
  if (metaThemeEl) metaThemeEl.setAttribute("content", spec.metaColor);

  tabs.forEach((tab) => {
    const active = tab.dataset.themeId === themeId;
    tab.setAttribute("aria-selected", active ? "true" : "false");
    tab.tabIndex = active ? 0 : -1;
    if (active && panel) {
      panel.setAttribute("aria-labelledby", tab.id);
    }
  });

  if (skinNameEl) skinNameEl.textContent = spec.name;
  if (skinDescEl) skinDescEl.textContent = spec.desc;
  if (skinFontEl) skinFontEl.textContent = spec.font;
  if (skinCornersEl) skinCornersEl.textContent = spec.corners;
  if (skinLayoutEl) skinLayoutEl.textContent = spec.layout;

  if (grid) {
    grid.classList.add("is-switching");
  }

  phoneCards.forEach((card) => {
    const key = card.dataset.screen;
    const img = card.querySelector("img");
    if (!img || !key) return;
    const screenInfo = SCREENS.find((s) => s.key === key);
    img.src = assetPath(themeId, key);
    img.alt = `${spec.name} theme ${screenInfo ? screenInfo.title : key} screen`;
  });

  if (switchTimer !== null) {
    window.clearTimeout(switchTimer);
  }
  switchTimer = window.setTimeout(() => {
    if (grid) grid.classList.remove("is-switching");
    switchTimer = null;
  }, 150);

  if (lightbox && lightbox.open) {
    renderLightboxScreen();
  }

  if (updateHash && window.location.hash !== `#${themeId}`) {
    history.replaceState(null, "", `#${themeId}`);
  }
}

tabs.forEach((tab, index) => {
  tab.addEventListener("click", () => {
    preloadOtherThemes();
    applyTheme(tab.dataset.themeId);
  });

  tab.addEventListener("keydown", (event) => {
    let nextIdx = null;
    if (event.key === "ArrowRight") nextIdx = (index + 1) % tabs.length;
    else if (event.key === "ArrowLeft") nextIdx = (index - 1 + tabs.length) % tabs.length;
    else if (event.key === "Home") nextIdx = 0;
    else if (event.key === "End") nextIdx = tabs.length - 1;
    if (nextIdx === null) return;

    event.preventDefault();
    preloadOtherThemes();
    const target = tabs[nextIdx];
    target.focus();
    applyTheme(target.dataset.themeId);
  });
});

filterBtns.forEach((btn) => {
  btn.addEventListener("click", () => {
    const target = btn.dataset.screenFilter || "all";
    if (grid) grid.setAttribute("data-filter", target);
    filterBtns.forEach((b) => {
      const active = b === btn;
      b.classList.toggle("is-active", active);
      b.setAttribute("aria-pressed", active ? "true" : "false");
    });
  });
});

function renderLightboxScreen() {
  const screen = SCREENS[currentScreenIdx];
  const spec = THEMES[currentTheme];
  if (!screen || !spec || !lbImg || !lbTitle || !lbSub) return;
  lbTitle.textContent = `${spec.name} · ${screen.title}`;
  lbSub.textContent = screen.sub;
  lbImg.src = assetPath(currentTheme, screen.key);
  lbImg.alt = `${spec.name} theme ${screen.title} screen`;
}

function canTransitionDisplay() {
  if (supportsDisplayTransitionCache !== undefined) return supportsDisplayTransitionCache;
  if (!window.CSS?.supports?.("transition-behavior", "allow-discrete") || !document.body) {
    supportsDisplayTransitionCache = false;
    return false;
  }
  const probe = document.createElement("div");
  probe.style.cssText = "transition: display 1s allow-discrete !important; display: block;";
  document.body.appendChild(probe);
  getComputedStyle(probe).display;
  probe.style.display = "none";
  supportsDisplayTransitionCache = getComputedStyle(probe).display === "block";
  probe.remove();
  return supportsDisplayTransitionCache;
}

function supportsTopLayerExit() {
  return window.CSS?.supports?.("overlay", "auto") && canTransitionDisplay();
}

async function closeTopLayer(dialogEl) {
  if (!dialogEl.open) return;
  if (!supportsTopLayerExit()) {
    dialogEl.setAttribute("data-closing", "");
    const animations = dialogEl.getAnimations({ subtree: true });
    if (animations.length > 0) {
      await Promise.race([
        Promise.allSettled(animations.map((a) => a.finished)),
        new Promise((resolve) => setTimeout(resolve, 400)),
      ]);
    }
    if (!dialogEl.hasAttribute("data-closing")) return;
    dialogEl.removeAttribute("data-closing");
  }
  dialogEl.close();
}

phoneCards.forEach((card) => {
  card.addEventListener("click", () => {
    preloadOtherThemes();
    const idx = SCREENS.findIndex((s) => s.key === card.dataset.screen);
    currentScreenIdx = idx >= 0 ? idx : 0;
    renderLightboxScreen();
    lightbox?.showModal();
  });
});

lbPrev?.addEventListener("click", () => {
  currentScreenIdx = (currentScreenIdx - 1 + SCREENS.length) % SCREENS.length;
  renderLightboxScreen();
});

lbNext?.addEventListener("click", () => {
  currentScreenIdx = (currentScreenIdx + 1) % SCREENS.length;
  renderLightboxScreen();
});

lbClose?.addEventListener("click", (event) => {
  if (!supportsTopLayerExit() && lightbox) {
    event.preventDefault();
    closeTopLayer(lightbox);
  }
});

if (lightbox) {
  lightbox.addEventListener("cancel", (event) => {
    if (!supportsTopLayerExit()) {
      event.preventDefault();
      closeTopLayer(lightbox);
    }
  });

  // Fallback light-dismiss for browsers without <dialog closedby="any">
  if (!("closedBy" in HTMLDialogElement.prototype)) {
    lightbox.addEventListener("click", (event) => {
      if (event.target !== lightbox) return;
      const rect = lightbox.getBoundingClientRect();
      const inside =
        rect.top <= event.clientY &&
        event.clientY <= rect.top + rect.height &&
        rect.left <= event.clientX &&
        event.clientX <= rect.left + rect.width;
      if (!inside) closeTopLayer(lightbox);
    });
  }
}

// Hash deep linking (#analog, #studio, etc.)
function initFromHash() {
  const candidate = window.location.hash.replace("#", "").toLowerCase();
  if (THEMES[candidate]) {
    applyTheme(candidate, { updateHash: false });
  }
}

window.addEventListener("hashchange", initFromHash);
initFromHash();

if ("requestIdleCallback" in window) {
  window.requestIdleCallback(preloadOtherThemes, { timeout: 2000 });
} else {
  window.setTimeout(preloadOtherThemes, 1200);
}
