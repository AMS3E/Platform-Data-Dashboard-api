package com.dashboard.platform.synchronization.dto;

/**
 * A pending reporting day on the platform's clock: {@code NOT_RELEASED} (the day is over there and its numbers are not
 * released yet), {@code IN_PROGRESS} (still running there), {@code NOT_STARTED} (not begun there yet).
 */
public enum PendingDayState {
    NOT_RELEASED,
    IN_PROGRESS,
    NOT_STARTED
}
