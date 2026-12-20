import { useCallback, useEffect, useRef, useState } from "react";

export type NavEntry =
  | { screen: "home" }
  | { screen: "settings" }
  | { screen: "create" }
  | { screen: "details"; alarmId: string }
  | { screen: "edit"; alarmId: string }
  | { screen: "delete-confirm"; alarmId: string };

export type NavScreen = NavEntry["screen"];

interface HistoryNavState {
  __ialarmNav: true;
  depth: number;
  entry: NavEntry;
}

declare global {
  interface Window {
    __ialarmHandleBack?: () => boolean;
  }
}

function entryToHash(entry: NavEntry): string {
  switch (entry.screen) {
    case "home":
      return "";
    case "settings":
      return "#settings";
    case "create":
      return "#create";
    case "details":
      return `#sequence/${encodeURIComponent(entry.alarmId)}`;
    case "edit":
      return `#edit/${encodeURIComponent(entry.alarmId)}`;
    case "delete-confirm":
      return `#delete/${encodeURIComponent(entry.alarmId)}`;
  }
}

function buildUrlForEntry(entry: NavEntry): string {
  const base = `${window.location.pathname}${window.location.search}`;
  const hash = entryToHash(entry);
  return hash ? `${base}${hash}` : base;
}

function isHistoryNavState(state: unknown): state is HistoryNavState {
  return (
    typeof state === "object" &&
    state !== null &&
    (state as Record<string, unknown>).__ialarmNav === true &&
    typeof (state as Record<string, unknown>).depth === "number" &&
    typeof (state as Record<string, unknown>).entry === "object"
  );
}

interface UseAppNavigationOptions {
  /** When true (e.g. alarm is ringing), system Back / Escape is ignored. */
  blockBack?: boolean;
}

/**
 * Manages the in-app screen stack and keeps it synchronized with:
 * - Browser / WebView History API (`pushState` / `replaceState` / `popstate`)
 * - Android system back gesture (left/right edge swipe) and hardware/accessibility Back button
 * - Desktop keyboard `Escape` key
 */
export function useAppNavigation(options: UseAppNavigationOptions = {}) {
  const { blockBack = false } = options;

  const [stack, setStack] = useState<NavEntry[]>([{ screen: "home" }]);
  const stackRef = useRef<NavEntry[]>(stack);
  const skipPopCountRef = useRef(0);
  const blockBackRef = useRef(blockBack);

  useEffect(() => {
    blockBackRef.current = blockBack;
  }, [blockBack]);

  const commitStack = useCallback((nextStack: NavEntry[]) => {
    stackRef.current = nextStack;
    setStack(nextStack);
  }, []);

  // Normalize initial base history entry at depth 0 so Android Back on Home backgrounds the app
  useEffect(() => {
    if (typeof window === "undefined") return;
    const baseState: HistoryNavState = {
      __ialarmNav: true,
      depth: 0,
      entry: { screen: "home" },
    };
    try {
      window.history.replaceState(baseState, "", buildUrlForEntry({ screen: "home" }));
    } catch {
      // Ignore restricted history environments
    }
  }, []);

  const push = useCallback(
    (entry: NavEntry) => {
      const current = stackRef.current;
      const top = current[current.length - 1];
      // Prevent duplicate push of identical top entry
      if (
        top.screen === entry.screen &&
        ("alarmId" in top ? top.alarmId : undefined) ===
          ("alarmId" in entry ? entry.alarmId : undefined)
      ) {
        return;
      }

      const nextStack = [...current, entry];
      const nextDepth = nextStack.length - 1;
      commitStack(nextStack);

      if (typeof window !== "undefined") {
        const navState: HistoryNavState = {
          __ialarmNav: true,
          depth: nextDepth,
          entry,
        };
        try {
          window.history.pushState(navState, "", buildUrlForEntry(entry));
        } catch {
          // Ignore restricted history environments
        }
      }
    },
    [commitStack]
  );

  const replaceTop = useCallback(
    (entry: NavEntry) => {
      const current = stackRef.current;
      const nextStack = [...current.slice(0, -1), entry];
      const depth = nextStack.length - 1;
      commitStack(nextStack);

      if (typeof window !== "undefined") {
        const navState: HistoryNavState = {
          __ialarmNav: true,
          depth,
          entry,
        };
        try {
          window.history.replaceState(navState, "", buildUrlForEntry(entry));
        } catch {
          // Ignore restricted history environments
        }
      }
    },
    [commitStack]
  );

  /**
   * Pops the top screen and moves browser/WebView history back by 1 step.
   * When [expectedScreen] is provided, only pops if the current top matches it
   * (prevents rapid double-clicks from accidentally popping an underlying screen).
   * Returns `true` if a screen was popped, `false` if already at Home.
   */
  const goBack = useCallback(
    (expectedScreen?: NavScreen): boolean => {
      const current = stackRef.current;
      if (current.length <= 1) return false;

      const top = current[current.length - 1];
      if (expectedScreen && top.screen !== expectedScreen) {
        return false;
      }

      const nextStack = current.slice(0, -1);
      commitStack(nextStack);

      if (typeof window !== "undefined") {
        const historyDepth = isHistoryNavState(window.history.state)
          ? window.history.state.depth
          : current.length - 1;
        if (historyDepth > nextStack.length - 1) {
          skipPopCountRef.current += 1;
          try {
            window.history.back();
          } catch {
            skipPopCountRef.current = Math.max(0, skipPopCountRef.current - 1);
          }
        }
      }

      return true;
    },
    [commitStack]
  );

  /**
   * Returns directly to Home (e.g., after deleting an alarm from Sequence Details
   * or its Delete Confirmation modal) and rewinds browser history to depth 0.
   */
  const goToHome = useCallback(() => {
    const current = stackRef.current;
    const delta = current.length - 1;
    if (delta <= 0) return;

    commitStack([{ screen: "home" }]);

    if (typeof window !== "undefined") {
      const historyDepth = isHistoryNavState(window.history.state)
        ? window.history.state.depth
        : delta;
      if (historyDepth > 0) {
        skipPopCountRef.current += 1;
        try {
          window.history.go(-historyDepth);
        } catch {
          skipPopCountRef.current = Math.max(0, skipPopCountRef.current - 1);
        }
      }
    }
  }, [commitStack]);

  // Listen for browser / WebView popstate (browser Back button, trackpad swipe, or WebView goBack)
  useEffect(() => {
    if (typeof window === "undefined") return;

    const handlePopState = (event: PopStateEvent) => {
      if (skipPopCountRef.current > 0) {
        skipPopCountRef.current -= 1;
        return;
      }

      if (blockBackRef.current) {
        // Re-push current top entry if Back is blocked (e.g., active ringing modal)
        const current = stackRef.current;
        const top = current[current.length - 1];
        const navState: HistoryNavState = {
          __ialarmNav: true,
          depth: current.length - 1,
          entry: top,
        };
        try {
          window.history.pushState(navState, "", buildUrlForEntry(top));
        } catch {
          // ignore
        }
        return;
      }

      const targetState = event.state;
      if (isHistoryNavState(targetState)) {
        const targetDepth = Math.max(0, targetState.depth);
        const current = stackRef.current;
        if (targetDepth === 0) {
          commitStack([{ screen: "home" }]);
        } else if (targetDepth < current.length) {
          const sliced = current.slice(0, targetDepth + 1);
          sliced[targetDepth] = targetState.entry;
          commitStack(sliced);
        } else {
          // Browser Forward navigation: rebuild minimal valid stack to target entry
          if (targetState.entry.screen === "edit" || targetState.entry.screen === "delete-confirm") {
            commitStack([
              { screen: "home" },
              { screen: "details", alarmId: targetState.entry.alarmId },
              targetState.entry,
            ]);
          } else {
            commitStack([{ screen: "home" }, targetState.entry]);
          }
        }
      } else {
        // Fallback if state is null (base URL)
        commitStack([{ screen: "home" }]);
      }
    };

    window.addEventListener("popstate", handlePopState);
    return () => window.removeEventListener("popstate", handlePopState);
  }, [commitStack]);

  // Expose synchronous handler for Android MainActivity OnBackPressedCallback
  useEffect(() => {
    if (typeof window === "undefined") return;

    window.__ialarmHandleBack = () => {
      if (blockBackRef.current) return true;
      return goBack();
    };

    return () => {
      delete window.__ialarmHandleBack;
    };
  }, [goBack]);

  // Support desktop / external keyboard Escape key to navigate back cleanly
  useEffect(() => {
    if (typeof window === "undefined") return;

    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      if (blockBackRef.current) return;
      if (stackRef.current.length <= 1) return;
      event.preventDefault();
      goBack();
    };

    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [goBack]);

  const topEntry = stack[stack.length - 1];

  return {
    stack,
    topEntry,
    canGoBack: stack.length > 1,
    push,
    replaceTop,
    goBack,
    goToHome,
  };
}
