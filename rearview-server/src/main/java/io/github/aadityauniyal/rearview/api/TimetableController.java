package io.github.aadityauniyal.rearview.api;

import io.github.aadityauniyal.rearview.gtfs.Route;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import java.util.ArrayList;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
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

    /** The stops matching a search: {@code total} of them, of which {@code stops} are the best. */
    public record CityStopsView(String city, String query, int total, List<StopView> stops) {
    }

    /** One direction of a route through a stop. */
    public record HeadingView(Integer directionId, String headsign) {
    }

    /**
     * A route at a stop, with the directions whose usual stops include it. {@code headings} is empty when only
     * short workings or other uncommon trips call there.
     */
    public record StopRouteView(String id, String name, String shortName, String longName, int type,
            List<HeadingView> headings) {
    }

    public record StopRoutesView(String city, StopView stop, List<StopRouteView> routes) {
    }

    static final int MAX_QUERY = 100;
    static final int MAX_LIMIT = 100;

    private final Timetables timetables;

    public TimetableController(Timetables timetables) {
        this.timetables = timetables;
    }

    @GetMapping("/api/cities/{city}/routes")
    public RoutesView routes(@PathVariable("city") String slug) {
        TimetableIndex index = timetables.index(slug);
        return new RoutesView(slug, index.routes().stream().map(r -> new RouteView(r.id(), r.displayName(),
                r.shortName(), r.longName(), r.type())).toList());
    }

    @GetMapping("/api/cities/{city}/stops")
    public CityStopsView cityStops(@PathVariable("city") String slug,
            @RequestParam(name = "q", defaultValue = "") String query,
            @RequestParam(name = "limit", defaultValue = "20") int limit) {
        if (query.length() > MAX_QUERY) {
            throw new BadRequestException("q is at most " + MAX_QUERY + " characters");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BadRequestException("limit must be 1 to " + MAX_LIMIT);
        }
        StopSearch.Matches matches = timetables.index(slug).stopSearch().find(query, limit);
        return new CityStopsView(slug, query, matches.total(), matches.stops().stream()
                .map(s -> new StopView(s.id(), s.name(), s.latitude(), s.longitude())).toList());
    }

    @GetMapping("/api/cities/{city}/stops/{stop}/routes")
    public StopRoutesView stopRoutes(@PathVariable("city") String slug, @PathVariable("stop") String stopId) {
        TimetableIndex index = timetables.index(slug);
        List<Route> routes = index.routesAt(stopId);
        Stop stop = index.gtfs().stops().get(stopId);
        if (stop == null || routes.isEmpty()) {
            throw new NotFoundException("no such stop");
        }
        List<StopRouteView> views = new ArrayList<>();
        for (Route route : routes) {
            List<HeadingView> headings = new ArrayList<>();
            for (TimetableIndex.Direction direction : index.directions(route.id()).orElseThrow()) {
                if (direction.stopIds().contains(stopId)) {
                    headings.add(new HeadingView(direction.directionId() < 0 ? null : direction.directionId(),
                            direction.headsign()));
                }
            }
            views.add(new StopRouteView(route.id(), route.displayName(), route.shortName(), route.longName(),
                    route.type(), headings));
        }
        return new StopRoutesView(slug, new StopView(stop.id(), stop.name(), stop.latitude(), stop.longitude()),
                views);
    }

    @GetMapping("/api/cities/{city}/routes/{route}/stops")
    public StopsView stops(@PathVariable("city") String slug, @PathVariable("route") String routeId) {
        TimetableIndex index = timetables.index(slug);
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
}
