package io.github.aadityauniyal.rearview.api;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The cities the server serves, so a client can offer a choice before it asks about any one of them. */
@RestController
public class CitiesController {

    /**
     * @param slug     the city's part of every other URL
     * @param timezone the zone its hours are counted in; UTC where its timetable names none
     * @param routes   routes in its current timetable
     * @param bounds   the area its buses' stops cover, for a map; null when its timetable places none
     * @param publisher   who publishes its data, to be credited on its pages; empty when there is no one
     * @param licenceNote what the publisher's licence asks its pages to say
     */
    public record CityView(String slug, String name, String timezone, int routes, TimetableIndex.Bounds bounds,
            String publisher, String licenceNote) {
    }

    public record CitiesView(List<CityView> cities) {
    }

    private final Cities cities;
    private final Timetables timetables;

    public CitiesController(Cities cities, Timetables timetables) {
        this.cities = cities;
        this.timetables = timetables;
    }

    /** Every city, by short name. */
    @GetMapping("/api/cities")
    public CitiesView cities() {
        List<CityView> views = cities.all().stream().map(city -> {
            TimetableIndex index = timetables.index(city);
            return new CityView(city.slug(), city.name(), index.zone().getId(), index.routes().size(),
                    index.bounds().orElse(null), city.credit().publisher(), city.credit().licenceNote());
        }).toList();
        return new CitiesView(views);
    }
}
