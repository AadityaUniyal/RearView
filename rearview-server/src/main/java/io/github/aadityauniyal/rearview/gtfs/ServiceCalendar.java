package io.github.aadityauniyal.rearview.gtfs;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Which days each service runs, from calendar.txt and calendar_dates.txt. A service runs on a date when its
 * weekly pattern covers that weekday and the date lies in its range, unless calendar_dates.txt adds or removes
 * that one date, which wins.
 *
 * <p>Some feeds give only calendar_dates.txt, listing every date a service runs; that works the same way. A feed
 * with neither file gets {@link #EVERY_DAY}, and the reader counts that as a problem so the admin knows the
 * schedule is assumed.
 */
public final class ServiceCalendar {

    /** Every service runs every day: the assumption when a feed gives no calendar at all. */
    public static final ServiceCalendar EVERY_DAY = new ServiceCalendar(Map.of(), Map.of(), true);

    private record Weekly(Set<DayOfWeek> days, LocalDate start, LocalDate end) {
    }

    private final Map<String, Weekly> weekly;
    private final Map<String, Map<LocalDate, Boolean>> exceptions;
    private final boolean everyDay;

    private ServiceCalendar(Map<String, Weekly> weekly, Map<String, Map<LocalDate, Boolean>> exceptions,
            boolean everyDay) {
        this.weekly = weekly;
        this.exceptions = exceptions;
        this.everyDay = everyDay;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Whether trips of this service run on this service date. An unknown service never runs. */
    public boolean runsOn(String serviceId, LocalDate date) {
        if (everyDay) {
            return true;
        }
        Boolean exception = exceptions.getOrDefault(serviceId, Map.of()).get(date);
        if (exception != null) {
            return exception;
        }
        Weekly pattern = weekly.get(serviceId);
        return pattern != null && pattern.days().contains(date.getDayOfWeek()) && !date.isBefore(pattern.start())
                && !date.isAfter(pattern.end());
    }

    /** Whether the calendar mentions this service at all. */
    public boolean knows(String serviceId) {
        return everyDay || weekly.containsKey(serviceId) || exceptions.containsKey(serviceId);
    }

    /** Whether this is the every-day assumption rather than a calendar the feed gave. */
    public boolean isAssumed() {
        return everyDay;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ServiceCalendar that && everyDay == that.everyDay && weekly.equals(that.weekly)
                && exceptions.equals(that.exceptions);
    }

    @Override
    public int hashCode() {
        return Objects.hash(weekly, exceptions, everyDay);
    }

    public static final class Builder {

        private final Map<String, Weekly> weekly = new HashMap<>();
        private final Map<String, Map<LocalDate, Boolean>> exceptions = new HashMap<>();

        private Builder() {
        }

        /** Adds a calendar.txt row; returns false if the service already had one. */
        public boolean weekly(String serviceId, Set<DayOfWeek> days, LocalDate start, LocalDate end) {
            if (end.isBefore(start)) {
                throw new IllegalArgumentException("service " + serviceId + " ends before it starts");
            }
            Set<DayOfWeek> copy = days.isEmpty() ? EnumSet.noneOf(DayOfWeek.class) : EnumSet.copyOf(days);
            return weekly.putIfAbsent(serviceId, new Weekly(copy, start, end)) == null;
        }

        /** Adds a calendar_dates.txt row: the service runs that date if {@code added}, else it does not. */
        public void exception(String serviceId, LocalDate date, boolean added) {
            exceptions.computeIfAbsent(serviceId, k -> new HashMap<>()).put(date, added);
        }

        public boolean isEmpty() {
            return weekly.isEmpty() && exceptions.isEmpty();
        }

        public ServiceCalendar build() {
            Map<String, Map<LocalDate, Boolean>> frozen = new HashMap<>();
            exceptions.forEach((service, dates) -> frozen.put(service, Map.copyOf(dates)));
            return new ServiceCalendar(Map.copyOf(weekly), Map.copyOf(frozen), false);
        }
    }
}
