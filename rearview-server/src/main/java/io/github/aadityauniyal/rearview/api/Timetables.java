package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Each city's {@link TimetableIndex}, built again only when the city's timetable has been replaced. */
@Component
public class Timetables {

    private final Cities cities;
    private final Map<String, TimetableIndex> indexes = new ConcurrentHashMap<>();

    public Timetables(Cities cities) {
        this.cities = cities;
    }

    /** The city, or 404 if the server does not serve it. */
    public City city(String slug) {
        return cities.find(slug).orElseThrow(() -> new NotFoundException("no such city"));
    }

    /** The index of a city's current timetable, or 404 if the server does not serve the city. */
    public TimetableIndex index(String slug) {
        return index(city(slug));
    }

    /** The index of a city's current timetable. */
    public TimetableIndex index(City city) {
        StaticGtfs gtfs = city.timetable().get();
        return indexes.compute(city.slug(), (k, held) -> held != null && held.gtfs() == gtfs ? held
                : new TimetableIndex(gtfs));
    }
}
