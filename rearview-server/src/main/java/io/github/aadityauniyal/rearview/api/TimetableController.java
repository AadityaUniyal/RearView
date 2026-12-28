package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** A city's routes, and the stops on each, from its static GTFS. */
@RestController
public class TimetableController {

    /** A route as the API shows it; {@code name} is what to put on a button. */
    public record RouteView(String id, String name, String shortName, String longName, int type) {
    }

    public record RoutesView(String city, List<RouteView> routes) {
    }

    public record StopView(String id, String name, double latitude, double longitude) {
    }

    /** One direction of a route; {@code directionId} is null when the timetable gives none. */
    public record DirectionView(Integer directionId, String headsign, List<StopView> stops) {
    }

    public record StopsView(String city, String routeId, List<DirectionView> directions) {
    }

    private final Cities cities;
    private final Map<String, TimetableIndex> indexes = new ConcurrentHashMap<>();

    public TimetableController(Cities cities) {
        this.cities = cities;
    }

    @GetMapping("/api/cities/{city}/routes")
    public RoutesView routes(@PathVariable("city") String slug) {
        TimetableIndex index = index(slug);
        return new RoutesView(slug, index.routes().stream().map(r -> new RouteView(r.id(), r.displayName(),
                r.shortName(), r.longName(), r.type())).toList());
    }

    @GetMapping("/api/cities/{city}/routes/{route}/stops")
    public StopsView stops(@PathVariable("city") String slug, @PathVariable("route") String routeId) {
        TimetableIndex index = index(slug);
        List<TimetableIndex.Direction> directions = index.directions(routeId)
                .orElseThrow(() -> new NotFoundException("no such route"));
        List<DirectionView> views = new ArrayList<>();
        for (TimetableIndex.Direction direction : directions) {
            List<StopView> stops = new ArrayList<>();
            for (String stopId : direction.stopIds()) {
                Stop stop = index.gtfs().stops().get(stopId);
                if (stop != null) {
                    stops.add(new StopView(stop.id(), stop.name(), stop.latitude(), stop.longitude()));
                }
            }
            views.add(new DirectionView(direction.directionId() < 0 ? null : direction.directionId(),
                    direction.headsign(), stops));
        }
        return new StopsView(slug, routeId, views);
    }

    /** The city's index for its current timetable, built again only when the timetable has been replaced. */
    private TimetableIndex index(String slug) {
        City city = cities.find(slug).orElseThrow(() -> new NotFoundException("no such city"));
        var gtfs = city.timetable().get();
        return indexes.compute(slug, (k, held) -> held != null && held.gtfs() == gtfs ? held
                : new TimetableIndex(gtfs));
    }
}
