import type { Config } from "tailwindcss";

const config: Config = {
  darkMode: ["class", '[data-theme="dark"]'],
  content: [
    "./src/pages/**/*.{js,ts,jsx,tsx,mdx}",
    "./src/components/**/*.{js,ts,jsx,tsx,mdx}",
    "./src/app/**/*.{js,ts,jsx,tsx,mdx}",
    "./src/lib/**/*.{js,ts,jsx,tsx,mdx}",
  ],
  theme: {
    extend: {
      colors: {
        canvas: "var(--bg-canvas)",
        surface: "var(--bg-surface)",
        elevated: "var(--bg-elevated)",
        subtle: "var(--bg-subtle)",
        inverse: "var(--bg-inverse)",
        ink: {
          DEFAULT: "var(--fg-primary)",
          primary: "var(--fg-primary)",
          secondary: "var(--fg-secondary)",
          muted: "var(--fg-muted)",
          inverse: "var(--fg-inverse)",
        },
        hairline: {
          DEFAULT: "var(--border-hairline)",
          strong: "var(--border-strong)",
          inverse: "var(--border-inverse)",
        },
        accent: {
          DEFAULT: "var(--accent)",
          hover: "var(--accent-hover)",
          active: "var(--accent-active)",
          ink: "var(--accent-ink)",
          tint: "var(--accent-tint)",
          border: "var(--accent-border)",
          ring: "var(--accent-ring)",
        },
        danger: {
          DEFAULT: "var(--status-danger)",
          tint: "var(--status-danger-tint)",
          border: "var(--status-danger-border)",
        },
        warning: {
          DEFAULT: "var(--status-warning)",
          tint: "var(--status-warning-tint)",
          border: "var(--status-warning-border)",
        },
      },
      fontFamily: {
        sans: ["var(--font-sans)"],
        editorial: ["var(--font-editorial)"],
        mono: ["var(--font-mono)"],
      },
      fontSize: {
        display: ["var(--text-display)", { lineHeight: "1.02", letterSpacing: "-0.035em" }],
        h1: ["var(--text-h1)", { lineHeight: "1.06", letterSpacing: "-0.03em" }],
        h2: ["var(--text-h2)", { lineHeight: "1.12", letterSpacing: "-0.025em" }],
        h3: ["var(--text-h3)", { lineHeight: "1.2", letterSpacing: "-0.015em" }],
      },
      borderRadius: {
        none: "var(--radius-none)",
        xs: "var(--radius-xs)",
        sm: "var(--radius-sm)",
        md: "var(--radius-md)",
        full: "var(--radius-full)",
      },
      maxWidth: {
        measure: "var(--measure-body)",
        editorial: "var(--container-max)",
      },
      height: {
        header: "var(--header-height)",
      },
      boxShadow: {
        none: "none",
      },
      transitionTimingFunction: {
        "out-expo": "var(--ease-out-expo)",
        editorial: "var(--ease-editorial)",
        crisp: "var(--ease-in-out-crisp)",
      },
      transitionDuration: {
        fast: "var(--duration-fast)",
        base: "var(--duration-base)",
        slow: "var(--duration-slow)",
      },
      zIndex: {
        sticky: "var(--z-sticky)",
        header: "var(--z-header)",
        drawer: "var(--z-drawer)",
        modal: "var(--z-modal)",
        toast: "var(--z-toast)",
      },
    },
  },
  plugins: [],
};

export default config;
