package com.dashboard.platform.analytics.dto;

/**
 * How far one data category has been published, judged against how late the platform has actually been publishing.
 *
 * <ul>
 *   <li>NOT_CHECKED: no sync has asked for this category yet.</li>
 *   <li>CURRENT: every day that can exist is stored.</li>
 *   <li>WAITING: recent days are not published yet, which is normal (or no publishing pattern is known yet).</li>
 *   <li>DELAYED: a day is missing although the platform usually has it by now.</li>
 *   <li>FAILED: the last request for this category failed.</li>
 *   <li>NO_DATA: asked for, but the platform has returned no day at all.</li>
 * </ul>
 */
public enum DataAvailabilityState {
    NOT_CHECKED,
    CURRENT,
    WAITING,
    DELAYED,
    FAILED,
    NO_DATA
}
