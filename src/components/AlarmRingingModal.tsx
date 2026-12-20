import { useEffect, useId, useRef, useState } from "react";
import { AlarmSequence, AppSettings } from "../types/alarm";
import { playTonePreview, stopTonePreview } from "../services/alarmApi";
import { BellRing, ChevronUp, Clock, RotateCcw } from "lucide-react";

interface AlarmRingingModalProps {
  alarm: AlarmSequence;
  settings: AppSettings;
  onDismiss: () => void;
  onSnooze: () => void;
}

const SWIPE_START_TOP_CUTOFF = 0.3;
const DISMISS_DISTANCE_FRACTION = 0.28;
const MIN_FLING_VELOCITY_PX_PER_SEC = 900;
const MIN_FLING_DISTANCE_PX = 64;

export const AlarmRingingModal: React.FC<AlarmRingingModalProps> = ({
  alarm,
  settings,
  onDismiss,
  onSnooze,
}) => {
  const titleId = useId();
  const dialogRef = useRef<HTMLDialogElement | null>(null);
  const actionHandledRef = useRef(false);
  const dismissTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const dragStateRef = useRef<{
    active: boolean;
    pointerId: number;
    startY: number;
    lastY: number;
    lastTime: number;
    velocityY: number;
    containerHeight: number;
  }>({
    active: false,
    pointerId: -1,
    startY: 0,
    lastY: 0,
    lastTime: 0,
    velocityY: 0,
    containerHeight: 0,
  });

  const [now, setNow] = useState(() => new Date());
  const [dragY, setDragY] = useState(0);
  const [isDragging, setIsDragging] = useState(false);
  const [isDismissing, setIsDismissing] = useState(false);
  const [swipeProgress, setSwipeProgress] = useState(0);
  const [hintPulse, setHintPulse] = useState(false);

  // Open native modal dialog in top layer
  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog && !dialog.open) {
      dialog.showModal();
    }
    return () => {
      if (dismissTimerRef.current) clearTimeout(dismissTimerRef.current);
      if (dialog?.open) {
        dialog.close();
      }
    };
  }, []);

  // Tick live clock every second while ringing
  useEffect(() => {
    const clockInterval = setInterval(() => {
      setNow(new Date());
    }, 1000);
    return () => clearInterval(clockInterval);
  }, []);

  // Play looped tone until dismissed or snoozed
  useEffect(() => {
    const sound = alarm.sound || settings.default_sound || "best_android_rington";
    const previewId = playTonePreview(sound);
    let latestId = previewId;
    const interval = setInterval(() => {
      latestId = playTonePreview(sound);
    }, 2500);

    return () => {
      clearInterval(interval);
      stopTonePreview(latestId);
    };
  }, [alarm.sound, settings.default_sound]);

  const snoozeMinutes = alarm.snooze_duration_minutes || settings.default_snooze_minutes || 10;
  const snoozeMax = alarm.snooze_max_count ?? 3;
  const snoozeCount = alarm.snooze_count ?? 0;
  const canSnooze = snoozeMax > 0 && snoozeCount < snoozeMax;
  const remainingSnoozes = Math.max(0, snoozeMax - snoozeCount);

  const hours = now.getHours();
  const minutes = now.getMinutes();
  const formattedTime =
    settings.time_format === "24h"
      ? `${hours.toString().padStart(2, "0")}:${minutes.toString().padStart(2, "0")}`
      : `${(hours % 12 || 12).toString().padStart(2, "0")}:${minutes.toString().padStart(2, "0")} ${hours >= 12 ? "PM" : "AM"}`;

  const triggerDismiss = () => {
    if (actionHandledRef.current) return;
    actionHandledRef.current = true;
    setIsDragging(false);
    setIsDismissing(true);
    setSwipeProgress(1);
    dismissTimerRef.current = setTimeout(() => {
      onDismiss();
    }, 200);
  };

  const triggerSnooze = () => {
    if (actionHandledRef.current || !canSnooze) return;
    actionHandledRef.current = true;
    onSnooze();
  };

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (actionHandledRef.current || isDismissing) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('[data-no-swipe="true"]')) return;

    const rect = e.currentTarget.getBoundingClientRect();
    const localY = e.clientY - rect.top;
    if (rect.height <= 0 || localY < rect.height * SWIPE_START_TOP_CUTOFF) return;

    e.currentTarget.setPointerCapture(e.pointerId);
    dragStateRef.current = {
      active: true,
      pointerId: e.pointerId,
      startY: e.clientY,
      lastY: e.clientY,
      lastTime: performance.now(),
      velocityY: 0,
      containerHeight: rect.height,
    };
    setIsDragging(true);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    const state = dragStateRef.current;
    if (!state.active || state.pointerId !== e.pointerId) return;

    const nowMs = performance.now();
    const dt = Math.max(1, nowMs - state.lastTime);
    state.velocityY = ((e.clientY - state.lastY) / dt) * 1000;
    state.lastY = e.clientY;
    state.lastTime = nowMs;

    const deltaY = Math.min(0, e.clientY - state.startY);
    const threshold = Math.max(1, state.containerHeight * DISMISS_DISTANCE_FRACTION);
    setDragY(deltaY);
    setSwipeProgress(Math.min(1, -deltaY / threshold));
  };

  const finishDrag = (e: React.PointerEvent<HTMLDivElement>, canceled: boolean) => {
    const state = dragStateRef.current;
    if (!state.active || state.pointerId !== e.pointerId) return;

    state.active = false;
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }

    const deltaY = Math.min(0, e.clientY - state.startY);
    const upwardDistance = -deltaY;
    const distanceThreshold = state.containerHeight * DISMISS_DISTANCE_FRACTION;
    const shouldDismiss =
      !canceled &&
      (upwardDistance >= distanceThreshold ||
        (state.velocityY <= -MIN_FLING_VELOCITY_PX_PER_SEC &&
          upwardDistance >= MIN_FLING_DISTANCE_PX));

    if (shouldDismiss) {
      triggerDismiss();
    } else {
      setIsDragging(false);
      setDragY(0);
      setSwipeProgress(0);
    }
  };

  const isReadyToRelease = swipeProgress >= 1;
  const contentTranslate = isDismissing ? "-100vh" : `${dragY}px`;
  const contentOpacity = isDismissing ? 0 : Math.max(0.45, 1 - swipeProgress * 0.45);

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      {...({ closedby: "none" } as Record<string, string>)}
      onCancel={(e) => e.preventDefault()}
      className="alarm-ringing-dialog"
    >
      <div
        onPointerDown={handlePointerDown}
        onPointerMove={handlePointerMove}
        onPointerUp={(e) => finishDrag(e, false)}
        onPointerCancel={(e) => finishDrag(e, true)}
        style={{ touchAction: "pan-x" }}
        className="relative flex flex-col justify-between w-full h-full bg-[#101114] text-[#e3e2e6] p-6 select-none overflow-hidden"
      >
        {/* Background Animated Glow */}
        <div
          aria-hidden="true"
          className="absolute inset-0 pointer-events-none flex items-center justify-center"
        >
          <div
            className="w-80 h-80 rounded-full blur-[100px] animate-pulse transition-colors duration-200"
            style={{
              backgroundColor: isReadyToRelease
                ? "rgba(64, 225, 126, 0.28)"
                : "rgba(200, 191, 255, 0.22)",
            }}
          />
        </div>

        {/* Swipeable Content Stack */}
        <div
          style={{
            transform: `translate3d(0, ${contentTranslate}, 0)`,
            opacity: contentOpacity,
            transition: isDragging
              ? "none"
              : "transform 220ms cubic-bezier(0.22, 1, 0.36, 1), opacity 220ms ease-out",
          }}
          className="relative z-10 flex flex-col justify-between h-full w-full max-w-sm mx-auto"
        >
          {/* Top Header */}
          <div className="flex flex-col items-center pt-8 space-y-2">
            <div className="w-16 h-16 rounded-full bg-[#c8bfff]/20 flex items-center justify-center text-[#c8bfff] ring-8 ring-[#c8bfff]/10 animate-bounce">
              <BellRing aria-hidden="true" className="w-8 h-8" />
            </div>
            <span className="text-xs uppercase tracking-widest font-bold text-[#c8bfff] mt-2">
              iAlarm · Interval Alarm
            </span>
            <h1 id={titleId} className="text-2xl font-bold text-white text-center">
              {alarm.name}
            </h1>
            <div className="inline-flex items-center gap-1.5 px-3 py-1 rounded-full bg-[#1b1b1f] border border-white/10 text-xs text-[#40e17e]">
              <RotateCcw aria-hidden="true" className="w-3.5 h-3.5" />
              <span>
                Occurrence {alarm.current_occurrence_index + 1} of {alarm.total_occurrences}
              </span>
            </div>
          </div>

          {/* Center Clock Display */}
          <div className="flex flex-col items-center justify-center py-8">
            <span className="text-6xl font-light tracking-tighter text-white tabular-nums drop-shadow-md">
              {formattedTime}
            </span>
            <span className="text-xs text-[#928f9d] mt-2">
              {now.toLocaleDateString(undefined, {
                weekday: "long",
                month: "short",
                day: "numeric",
              })}
            </span>
          </div>

          {/* Bottom Controls: Tap to Snooze + Swipe Up to Dismiss */}
          <div className="flex flex-col items-center gap-7 pb-8 w-full">
            <button
              type="button"
              data-no-swipe="true"
              disabled={!canSnooze}
              onClick={triggerSnooze}
              className={`min-h-14 px-8 rounded-full border font-semibold text-base flex items-center justify-center gap-2 transition-all focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#c8bfff] ${
                canSnooze
                  ? "bg-[#1b1b1f] border-white/15 text-[#e3e2e6] hover:bg-[#292a2d] active:scale-95 cursor-pointer"
                  : "bg-[#1b1b1f]/50 border-white/5 text-[#928f9d]/60 cursor-not-allowed"
              }`}
            >
              <Clock aria-hidden="true" className="w-5 h-5 text-[#c8bfff]" />
              <span>
                {canSnooze
                  ? snoozeCount > 0
                    ? `Snooze (${snoozeMinutes}m · ${remainingSnoozes} left)`
                    : `Snooze (${snoozeMinutes}m)`
                  : "Snooze limit reached"}
              </span>
            </button>

            {/* Swipe-Up Dismiss Handle (keyboard-activatable, touch requires swipe) */}
            <button
              type="button"
              onClick={(e) => {
                if (e.detail === 0) {
                  triggerDismiss();
                } else {
                  setHintPulse(true);
                  setTimeout(() => setHintPulse(false), 450);
                }
              }}
              aria-label="Swipe up or press Enter to dismiss alarm"
              className="flex flex-col items-center gap-1.5 py-2 px-6 rounded-2xl bg-transparent text-center focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-[#c8bfff]"
            >
              <div
                aria-hidden="true"
                className={`flex flex-col items-center -space-y-2.5 transition-transform duration-200 ${
                  isDragging ? "" : "animate-swipe-chevron"
                } ${hintPulse ? "-translate-y-3" : ""}`}
              >
                <ChevronUp
                  className={`w-6 h-6 transition-colors ${
                    isReadyToRelease ? "text-[#40e17e]" : "text-[#c8bfff]"
                  }`}
                />
                <ChevronUp
                  className={`w-6 h-6 opacity-60 transition-colors ${
                    isReadyToRelease ? "text-[#40e17e]" : "text-[#c8bfff]"
                  }`}
                />
              </div>
              <span
                className={`text-sm font-semibold tracking-wide transition-colors ${
                  isReadyToRelease ? "text-[#40e17e]" : "text-[#e3e2e6]"
                }`}
              >
                {isReadyToRelease ? "Release to dismiss" : "Swipe up to dismiss"}
              </span>
              {/* Subtle Progress Pill */}
              <div
                aria-hidden="true"
                className="w-28 h-1 rounded-full bg-white/10 overflow-hidden mt-1"
              >
                <div
                  className="h-full rounded-full transition-colors"
                  style={{
                    width: `${Math.max(14, Math.round(swipeProgress * 100))}%`,
                    backgroundColor: isReadyToRelease ? "#40e17e" : "#c8bfff",
                  }}
                />
              </div>
            </button>
          </div>
        </div>
      </div>
    </dialog>
  );
};
