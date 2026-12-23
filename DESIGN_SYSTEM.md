# CricketScoreBoard Design System (`Pavilion Precision`)

> **Living Source of Truth (Section 14):** This document defines the authoritative Apple-inspired visual language, design tokens, typography, spacing, depth, accessibility, and screen-flow specifications implemented in `CricketScoreBoard`.

---

## 1. Brand Identity & Design Philosophy
- **Philosophy:** Clarity over decoration, content over containers, generous whitespace, tabular numeric precision for cricket scores, and calm operational focus under bright sunlight or night-stadium dark mode.
- **Brand Emblem:** [`ic_brand_emblem.xml`](app/src/main/res/drawable/ic_brand_emblem.xml) — a scalable geometric vector mark (three architectural stumps, champagne-brass bails, and a midnight-slate baseline inside an Obsidian squircle). Zero noisy raster clip-art.

---

## 2. Colour Tokens (`colors.xml` & `values-night/colors.xml`)

| Token | Light Mode (*Alabaster & Midnight*) | Dark Mode (*Obsidian & Silver*) | Role |
| :--- | :--- | :--- | :--- |
| `Color_Background` | `#F5F5F7` | `#0B0C0E` | Primary screen canvas |
| `colorSurface` | `#FFFFFF` | `#16181D` | Grouped inset panels & sheets |
| `colorSurfaceElevated` | `#EFEFF4` | `#1F2229` | Stat wells, segmented controls |
| `colorSurfaceHeader` | `#12151A` | `#12151A` | High-contrast sunlight-legible live scoreboard header |
| `colorPrimary` | `#1C3D5A` | `#64A1E8` | Primary brand actions & active indicators |
| `colorAccent` | `#8C6A3E` | `#D4AF7A` | Restrained champagne-brass highlights |
| `colorTextPrimary` | `#1D1D1F` | `#F5F5F7` | Headlines, scores, primary body |
| `colorTextSecondary` | `#6E6E73` | `#98989D` | Subtitles, section eyebrows, metadata |
| `colorOutline` / `colorDivider` | `#D8D8DF` / `#E8E8ED` | `#2C303A` / `#23262F` | Crisp `0.75dp`–`1dp` hairline separators |
| `colorSuccess` / `colorWarning` / `colorDanger` | `#1E7E34` / `#B25E09` / `#C92A2A` | `#34C759` / `#FF9F0A` / `#FF453A` | Semantic states only |

---

## 3. Typography & Tabular Numerics (`styles.xml`)
- **Display / Large Title:** `28sp`, `sans-serif-medium`, `letterSpacing="-0.02"`.
- **Screen Title (`TextAppearance.Cricket.ScreenTitle`):** `22sp`, `sans-serif-medium`, `colorTextPrimary`.
- **Section Eyebrow (`TextAppearance.Cricket.SectionTitle`):** `13sp`, `sans-serif-medium`, `letterSpacing="0.04"`, `colorTextSecondary`.
- **Live Score Numerals:** `38sp`, bold, `fontFeatureSettings="tnum"` (tabular lining figures prevent digit jitter during ball-by-ball updates).
- **Button Casing:** Natural sentence/title case (`textAllCaps="false"`) across all interactive controls.

---

## 4. Layout, Depth & Interaction Patterns
- **Spacing Scale:** `4dp` (`xs`), `8dp` (`sm`), `14dp` (`md`), `20dp` (`lg`), `28dp` (`xl`).
- **Grouped Inset Containers:** Rounded `16dp` surfaces (`rectangle.xml`) with subtle `1dp` hairlines (`colorDivider`) and zero heavy drop shadows.
- **Minimum Touch Target:** `48dp × 48dp` enforced on all scoring buttons, checkboxes, radio controls, and list rows.
- **Accessibility:** Supports dynamic Android font scaling (`sp`), screen-reader `contentDescription` labels, high-contrast sunlight headers, and non-color-only status text (`[PROVISIONAL]`, `[CONFIRMED]`, `Sync: ...`).
