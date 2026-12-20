import { useState, useEffect, useCallback } from "react";
import {
  AlarmSequence,
  AppSettings,
  CreateAlarmPayload,
  NativePermissionStatus,
} from "./types/alarm";
import { AlarmApi } from "./services/alarmApi";
import { useAppNavigation } from "./hooks/useAppNavigation";
import { HomeOverview } from "./components/HomeOverview";
import { CreateAlarmModal } from "./components/CreateAlarmModal";
import { SequenceDetailsModal } from "./components/SequenceDetailsModal";
import { SettingsView } from "./components/SettingsView";
import { AlarmRingingModal } from "./components/AlarmRingingModal";
import "./App.css";

export function App() {
  const [alarms, setAlarms] = useState<AlarmSequence[]>([]);
  const [settings, setSettings] = useState<AppSettings>({
    display_theme: "dark",
    time_format: "12h",
    default_snooze_minutes: 10,
    default_vibration: true,
    default_gradual_volume: true,
    default_sound: "best_android_rington",
    battery_optimization_unrestricted: true,
    exact_alarm_permission_granted: true,
    full_screen_intent_allowed: true,
    notifications_allowed: true,
  });
  const [permissions, setPermissions] = useState<NativePermissionStatus>({
    exact_alarm_granted: true,
    notifications_granted: true,
    full_screen_intent_allowed: true,
    battery_optimization_unrestricted: true,
  });
  const [ringingAlarm, setRingingAlarm] = useState<AlarmSequence | null>(null);

  const nav = useAppNavigation({ blockBack: ringingAlarm !== null });

  const isSettingsOpen = nav.stack.some((entry) => entry.screen === "settings");
  const detailsEntry = [...nav.stack]
    .reverse()
    .find((entry) => entry.screen === "details" || entry.screen === "delete-confirm");
  const editEntry = nav.topEntry.screen === "edit" ? nav.topEntry : null;
  const isCreateOpen = nav.topEntry.screen === "create" || nav.topEntry.screen === "edit";
  const isDeleteConfirmOpen = nav.topEntry.screen === "delete-confirm";

  const detailAlarm =
    detailsEntry && "alarmId" in detailsEntry
      ? alarms.find((a) => a.id === detailsEntry.alarmId) ?? null
      : null;
  const editingAlarm = editEntry ? alarms.find((a) => a.id === editEntry.alarmId) ?? null : null;

  const loadData = useCallback(async () => {
    try {
      await AlarmApi.requestNotificationPermission();
      const [loadedAlarms, loadedSettings, perms] = await Promise.all([
        AlarmApi.getAlarms(),
        AlarmApi.getAppSettings(),
        AlarmApi.checkNativePermissions(),
      ]);
      setAlarms(loadedAlarms);
      setSettings(loadedSettings);
      setPermissions(perms);
    } catch (e) {
      console.error("Failed to load initial data:", e);
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  // Web preview fallback only (in a desktop browser without native Android AlarmManager)
  useEffect(() => {
    // In Tauri / Android, native AlarmManager and AlarmPlaybackService handle all alarms natively.
    if (typeof window !== "undefined" && "__TAURI_INTERNALS__" in window) return;

    const interval = setInterval(() => {
      if (ringingAlarm) return;
      const now = Date.now();
      // In browser preview, only trigger if due within the last 5 seconds (not an old past alarm)
      const due = alarms.find(
        (a) =>
          a.enabled &&
          a.next_trigger_time &&
          a.next_trigger_time <= now &&
          now - a.next_trigger_time < 5000 &&
          a.state !== "completed" &&
          a.state !== "disabled"
      );
      if (due) {
        setRingingAlarm(due);
      }
    }, 1000);

    return () => clearInterval(interval);
  }, [alarms, ringingAlarm]);

  // Theme application to body/html
  useEffect(() => {
    const applyTheme = () => {
      let isDark = true;
      if (settings.display_theme === "light") {
        isDark = false;
      } else if (settings.display_theme === "dark") {
        isDark = true;
      } else if (settings.display_theme === "system") {
        isDark =
          typeof window !== "undefined" && window.matchMedia
            ? window.matchMedia("(prefers-color-scheme: dark)").matches
            : true;
      }

      if (isDark) {
        document.documentElement.classList.add("dark");
        document.documentElement.classList.remove("light");
        document.documentElement.style.colorScheme = "dark";
      } else {
        document.documentElement.classList.remove("dark");
        document.documentElement.classList.add("light");
        document.documentElement.style.colorScheme = "light";
      }
    };

    applyTheme();

    if (
      settings.display_theme === "system" &&
      typeof window !== "undefined" &&
      window.matchMedia
    ) {
      const mediaQuery = window.matchMedia("(prefers-color-scheme: dark)");
      const handler = () => applyTheme();
      mediaQuery.addEventListener("change", handler);
      return () => mediaQuery.removeEventListener("change", handler);
    }
  }, [settings.display_theme]);

  const handleToggleAlarm = async (id: string, enabled: boolean) => {
    try {
      const updated = await AlarmApi.toggleAlarm(id, enabled);
      setAlarms((prev) => prev.map((a) => (a.id === id ? updated : a)));
    } catch (e) {
      console.error("Failed to toggle alarm:", e);
    }
  };

  const handleSaveAlarm = async (payload: CreateAlarmPayload) => {
    if (editingAlarm) {
      const cadenceChanged =
        payload.start_time !== editingAlarm.start_time ||
        payload.interval_value !== editingAlarm.interval_value ||
        payload.interval_unit !== editingAlarm.interval_unit ||
        payload.total_occurrences !== editingAlarm.total_occurrences ||
        payload.repetition_mode !== editingAlarm.repetition_mode;

      const isCompleted = editingAlarm.state === "completed";
      const shouldResetIndex = cadenceChanged || isCompleted;

      const updated: AlarmSequence = {
        ...editingAlarm,
        ...payload,
        current_occurrence_index: shouldResetIndex ? 0 : editingAlarm.current_occurrence_index,
        state: isCompleted ? "scheduled" : editingAlarm.state,
        enabled: isCompleted ? true : editingAlarm.enabled,
        snoozed_until: shouldResetIndex ? null : editingAlarm.snoozed_until,
        snooze_count: shouldResetIndex ? 0 : editingAlarm.snooze_count,
        updated_at: Date.now(),
      };
      const res = await AlarmApi.updateAlarm(updated);
      setAlarms((prev) => prev.map((a) => (a.id === res.id ? res : a)));
      nav.goBack("edit");
    } else {
      const created = await AlarmApi.createAlarm(payload);
      setAlarms((prev) => [...prev, created]);
      nav.goBack("create");
    }
  };

  const handleDeleteAlarm = async (id: string) => {
    try {
      await AlarmApi.deleteAlarm(id);
      setAlarms((prev) => prev.filter((a) => a.id !== id));
      nav.goToHome();
    } catch (e) {
      console.error("Failed to delete alarm:", e);
    }
  };

  const handleSkipNext = async (id: string) => {
    try {
      const updated = await AlarmApi.skipNextOccurrence(id);
      setAlarms((prev) => prev.map((a) => (a.id === id ? updated : a)));
    } catch (e) {
      console.error("Failed to skip next occurrence:", e);
    }
  };

  const handleDismissRinging = async () => {
    if (!ringingAlarm) return;
    try {
      const updated = await AlarmApi.dismissOccurrence(ringingAlarm.id);
      setAlarms((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
    } finally {
      setRingingAlarm(null);
    }
  };

  const handleSnoozeRinging = async () => {
    if (!ringingAlarm) return;
    try {
      const updated = await AlarmApi.snoozeOccurrence(ringingAlarm.id);
      setAlarms((prev) => prev.map((a) => (a.id === updated.id ? updated : a)));
    } finally {
      setRingingAlarm(null);
    }
  };

  const handleDuplicate = async (alarm: AlarmSequence) => {
    const payload: CreateAlarmPayload = {
      name: `${alarm.name} (Copy)`,
      category: alarm.category,
      start_time: alarm.start_time,
      interval_value: alarm.interval_value,
      interval_unit: alarm.interval_unit,
      total_occurrences: alarm.total_occurrences,
      repetition_mode: alarm.repetition_mode,
      selected_weekdays: alarm.selected_weekdays,
      sound: alarm.sound,
      vibration: alarm.vibration,
      snooze_duration_minutes: alarm.snooze_duration_minutes,
      snooze_max_count: alarm.snooze_max_count,
      gradual_volume: alarm.gradual_volume,
    };
    const created = await AlarmApi.createAlarm(payload);
    setAlarms((prev) => [...prev, created]);
    nav.replaceTop({ screen: "details", alarmId: created.id });
  };

  return (
    <div className="relative min-h-screen bg-[#121316] text-[#e3e2e6] selection:bg-[#c8bfff] selection:text-[#121316]">
      {/* Main Views */}
      {!isSettingsOpen ? (
        <HomeOverview
          alarms={alarms}
          settings={settings}
          onSelectAlarm={(a) => nav.push({ screen: "details", alarmId: a.id })}
          onToggleAlarm={handleToggleAlarm}
          onCreateNew={() => nav.push({ screen: "create" })}
          onOpenSettings={() => nav.push({ screen: "settings" })}
        />
      ) : (
        <SettingsView
          settings={settings}
          permissions={permissions}
          onUpdateSettings={async (newSet) => {
            const updated = await AlarmApi.updateAppSettings(newSet);
            setSettings(updated);
          }}
          onClose={() => nav.goBack("settings")}
        />
      )}

      {/* Sequence Details Modal */}
      {detailAlarm && !isCreateOpen && (
        <SequenceDetailsModal
          alarm={detailAlarm}
          settings={settings}
          showDeleteConfirm={isDeleteConfirmOpen}
          onOpenDeleteConfirm={() => nav.push({ screen: "delete-confirm", alarmId: detailAlarm.id })}
          onCancelDeleteConfirm={() => nav.goBack("delete-confirm")}
          onClose={() => nav.goBack("details")}
          onToggle={(enabled) => handleToggleAlarm(detailAlarm.id, enabled)}
          onSkipNext={() => handleSkipNext(detailAlarm.id)}
          onEdit={() => nav.push({ screen: "edit", alarmId: detailAlarm.id })}
          onDuplicate={() => handleDuplicate(detailAlarm)}
          onDelete={() => handleDeleteAlarm(detailAlarm.id)}
        />
      )}

      {/* Create / Edit Modal */}
      {isCreateOpen && (
        <CreateAlarmModal
          initialAlarm={editingAlarm}
          settings={settings}
          onClose={() => nav.goBack(editingAlarm ? "edit" : "create")}
          onSave={handleSaveAlarm}
        />
      )}

      {/* Ringing Modal (when active in foreground) */}
      {ringingAlarm && (
        <AlarmRingingModal
          alarm={ringingAlarm}
          settings={settings}
          onDismiss={handleDismissRinging}
          onSnooze={handleSnoozeRinging}
        />
      )}
    </div>
  );
}

export default App;
