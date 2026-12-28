package io.github.aadityauniyal.rearview.sim;

import com.google.transit.realtime.GtfsRealtime.FeedEntity;
import com.google.transit.realtime.GtfsRealtime.FeedHeader;
import com.google.transit.realtime.GtfsRealtime.FeedMessage;
import com.google.transit.realtime.GtfsRealtime.Position;
import com.google.transit.realtime.GtfsRealtime.TripDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehicleDescriptor;
import com.google.transit.realtime.GtfsRealtime.VehiclePosition;
import io.github.aadityauniyal.rearview.gtfs.StaticGtfs;
import io.github.aadityauniyal.rearview.gtfs.Stop;
import io.github.aadityauniyal.rearview.gtfs.StopTime;
import io.github.aadityauniyal.rearview.gtfs.Trip;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.TreeMap;

/**
 * A GTFS-Realtime vehicle positions feed generated from a static GTFS, for building and testing RearView without
 * a publisher's feed or key.
 *
 * <p>Every trip in the timetable runs once on the service day; service calendars are not read yet. Each trip
 * starts late or early by a random delay and each segment runs faster or slower than scheduled, so buses bunch
 * and spread as real ones do. Vehicles are reused: a bus that finishes a trip takes a trip back the other way
 * after at least five minutes. While on a trip a vehicle reports its position every few seconds, and a snapshot
 * holds each vehicle's latest report, as a live feed does.
 *
 * <p>Faults are drawn from the options: lost reports, vehicles listed twice, vehicles that never give their trip,
 * reports with no GPS fix, and vehicle clocks that run fast or slow. The bus's true position and the true time it
 * reached each stop are kept, so later stages can be measured against the right answer.
 *
 * <p>A snapshot depends only on the timetable, the options and the time asked for: every random choice is drawn
 * from the seed and the ids involved, so the same inputs give the same bytes in any order.
 */
public final class FeedSimulator {

    private static final int LAYOVER_SECONDS = 300;

    private static final long SALT_GAP = 1;
    private static final long SALT_JITTER = 2;
    private static final long SALT_NO_FIX = 3;
    private static final long SALT_DUPLICATE = 4;

    private final SimulationOptions options;
    private final List<SimTrip> trips = new ArrayList<>();
    private final Map<String, SimTrip> byTripId = new HashMap<>();
    private final List<TrueArrival> arrivals = new ArrayList<>();
    private final int vehicles;
    private final int skippedTrips;

    public FeedSimulator(StaticGtfs gtfs, SimulationOptions options) {
        this.options = options;
        int skipped = 0;
        List<String> tripIds = new ArrayList<>(gtfs.trips().keySet());
        tripIds.sort(null);
        for (int index = 0; index < tripIds.size(); index++) {
            Trip trip = gtfs.trips().get(tripIds.get(index));
            SimTrip sim = SimTrip.of(trip, gtfs.stopTimes(trip.id()), gtfs.stops(), options, index);
            if (sim == null) {
                skipped++;
                continue;
            }
            trips.add(sim);
            byTripId.put(trip.id(), sim);
        }
        this.skippedTrips = skipped;
        trips.sort(Comparator.comparingLong((SimTrip t) -> t.start).thenComparing(t -> t.tripId));
        this.vehicles = assignVehicles();
        for (SimTrip trip : trips) {
            for (int i = 0; i < trip.stopIds.length; i++) {
                arrivals.add(new TrueArrival(trip.tripId, trip.routeId, trip.stopIds[i], trip.sequences[i],
                        trip.vehicleId, trip.arrive[i], trip.scheduled[i]));
            }
        }
        arrivals.sort(Comparator.comparingLong(TrueArrival::arrivalSeconds).thenComparing(TrueArrival::tripId));
    }

    /** Vehicles needed to run the timetable. */
    public int vehicles() {
        return vehicles;
    }

    /** Trips left out because they have fewer than two timed stops. */
    public int skippedTrips() {
        return skippedTrips;
    }

    /** When the first trip leaves, in POSIX seconds; 0 if no trip runs. */
    public long firstDeparture() {
        return trips.isEmpty() ? 0 : trips.get(0).start;
    }

    /** When the last trip ends, in POSIX seconds; 0 if no trip runs. */
    public long lastArrival() {
        return trips.stream().mapToLong(t -> t.end).max().orElse(0);
    }

    /** Every stop reached on the service day, in time order. */
    public List<TrueArrival> trueArrivals() {
        return List.copyOf(arrivals);
    }

    /** Trips whose bus never reports its trip, so its pings cannot be tied to a route or a timetable. */
    public List<String> tripsWithoutTripId() {
        return trips.stream().filter(t -> !t.reportsTrip).map(t -> t.tripId).sorted().toList();
    }

    /** Where a trip's bus truly is at a moment, or empty if the trip is not running then. */
    public Optional<SimulatedPosition> truePosition(String tripId, long epochSecond) {
        SimTrip trip = byTripId.get(tripId);
        if (trip == null || epochSecond < trip.start || epochSecond > trip.end) {
            return Optional.empty();
        }
        return Optional.of(trip.positionAt(epochSecond));
    }

    /** The feed as it would read at a moment, encoded as a GTFS-Realtime message. */
    public byte[] snapshotAt(long epochSecond) {
        FeedMessage.Builder message = FeedMessage.newBuilder().setHeader(FeedHeader.newBuilder()
                .setGtfsRealtimeVersion("2.0")
                .setIncrementality(FeedHeader.Incrementality.FULL_DATASET)
                .setTimestamp(epochSecond));
        for (SimTrip trip : trips) {
            if (trip.start > epochSecond) {
                break;
            }
            if (epochSecond > trip.end) {
                continue;
            }
            long pingTime = latestPing(trip, epochSecond);
            if (pingTime < 0) {
                continue;
            }
            FeedEntity entity = entity(trip, pingTime, "e-" + trip.vehicleId);
            message.addEntity(entity);
            if (unit(trip.vehicleIndex, epochSecond, SALT_DUPLICATE) < options.duplicateRate()) {
                message.addEntity(entity.toBuilder().setId("e-" + trip.vehicleId + "-again"));
            }
        }
        return message.build().toByteArray();
    }

    private FeedEntity entity(SimTrip trip, long pingTime, String entityId) {
        SimulatedPosition truth = trip.positionAt(pingTime);
        Position.Builder position = Position.newBuilder();
        if (unit(trip.vehicleIndex, pingTime, SALT_NO_FIX) < options.noFixRate()) {
            position.setLatitude(0f).setLongitude(0f);
        } else {
            position.setLatitude((float) truth.latitude()).setLongitude((float) truth.longitude())
                    .setBearing((float) truth.bearing()).setSpeed((float) truth.speed());
        }
        VehiclePosition.Builder vehicle = VehiclePosition.newBuilder()
                .setVehicle(VehicleDescriptor.newBuilder().setId(trip.vehicleId))
                .setPosition(position)
                .setTimestamp(pingTime + trip.clockSkew);
        if (trip.reportsTrip) {
            vehicle.setTrip(TripDescriptor.newBuilder().setTripId(trip.tripId).setRouteId(trip.routeId));
        }
        return FeedEntity.newBuilder().setId(entityId).setVehicle(vehicle).build();
    }

    /**
     * The true time of the vehicle's latest report at or before a moment, or -1 if it has not reported yet on
     * this trip. Report k is due at start + k × interval, moved by up to the jitter, and is lost with the gap rate.
     */
    private long latestPing(SimTrip trip, long epochSecond) {
        int interval = options.pingIntervalSeconds();
        long k = (epochSecond - trip.start) / interval + 1;
        for (; k >= 0; k--) {
            long due = pingTime(trip, k);
            if (due > epochSecond || due > trip.end) {
                continue;
            }
            if (unit(trip.vehicleIndex, trip.start + k, SALT_GAP) < options.gapRate()) {
                continue;
            }
            return due;
        }
        return -1;
    }

    private long pingTime(SimTrip trip, long k) {
        int jitter = options.pingJitterSeconds();
        long offset = 0;
        if (jitter > 0) {
            offset = Math.round(unit(trip.vehicleIndex, trip.start + k, SALT_JITTER) * 2 * jitter) - jitter;
        }
        return Math.max(trip.start, trip.start + k * options.pingIntervalSeconds() + offset);
    }

    private double unit(long a, long b, long salt) {
        return unit(options.seed(), a, b, salt);
    }

    /** A number in [0, 1) that depends only on its inputs. */
    static double unit(long seed, long a, long b, long salt) {
        long mixed = seed;
        mixed = mix(mixed ^ a);
        mixed = mix(mixed ^ b);
        mixed = mix(mixed ^ salt);
        return (mixed >>> 11) * 0x1.0p-53;
    }

    private static long mix(long z) {
        z = (z + 0x9E3779B97F4A7C15L) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    /**
     * Gives each trip a vehicle. A trip takes the vehicle that has waited longest at its first stop, having
     * finished a trip the other way on the same route at least a layover earlier; otherwise a new vehicle.
     */
    private int assignVehicles() {
        Map<String, List<SimTrip>> lastTripOfVehicle = new TreeMap<>();
        List<SimTrip> fleet = new ArrayList<>();
        for (SimTrip trip : trips) {
            SimTrip previous = null;
            List<SimTrip> onRoute = lastTripOfVehicle.computeIfAbsent(trip.routeId, k -> new ArrayList<>());
            for (SimTrip candidate : onRoute) {
                boolean atOrigin = candidate.lastStopId.equals(trip.firstStopId);
                if (atOrigin && candidate.end + LAYOVER_SECONDS <= trip.start
                        && (previous == null || candidate.end < previous.end)) {
                    previous = candidate;
                }
            }
            if (previous == null) {
                trip.vehicleIndex = fleet.size();
                fleet.add(trip);
            } else {
                onRoute.remove(previous);
                trip.vehicleIndex = previous.vehicleIndex;
            }
            onRoute.add(trip);
            trip.vehicleId = String.format("SIM-%04d", trip.vehicleIndex + 1);
            trip.reportsTrip = unit(options.seed(), trip.vehicleIndex, -1, 5) >= options.missingTripRate();
            trip.clockSkew = Math.round(gaussian(trip.vehicleIndex, 6) * options.clockSkewSeconds());
        }
        return fleet.size();
    }

    private double gaussian(long a, long salt) {
        return new SplittableRandom(Double.doubleToLongBits(unit(options.seed(), a, -2, salt))).nextGaussian();
    }

    /** One trip as it actually runs. */
    private static final class SimTrip {
        String tripId;
        String routeId;
        String firstStopId;
        String lastStopId;
        String[] stopIds;
        int[] sequences;
        double[] lat;
        double[] lon;
        long[] arrive;
        long[] depart;
        long[] scheduled;
        long start;
        long end;
        int vehicleIndex;
        String vehicleId;
        boolean reportsTrip;
        long clockSkew;

        static SimTrip of(Trip trip, List<StopTime> times, Map<String, Stop> stops, SimulationOptions options,
                int index) {
            if (times.size() < 2 || times.stream().anyMatch(t -> !t.hasTimes())) {
                return null;
            }
            int n = times.size();
            SimTrip sim = new SimTrip();
            sim.tripId = trip.id();
            sim.routeId = trip.routeId();
            sim.stopIds = new String[n];
            sim.sequences = new int[n];
            sim.lat = new double[n];
            sim.lon = new double[n];
            sim.arrive = new long[n];
            sim.depart = new long[n];
            sim.scheduled = new long[n];
            SplittableRandom random = new SplittableRandom(mix(options.seed() ^ mix(index)));
            long day = options.serviceDayStart();
            double delay = Math.max(-60, random.nextGaussian() * options.delaySeconds());
            for (int i = 0; i < n; i++) {
                StopTime time = times.get(i);
                Stop stop = stops.get(time.stopId());
                sim.stopIds[i] = time.stopId();
                sim.sequences[i] = time.sequence();
                sim.lat[i] = stop.latitude();
                sim.lon[i] = stop.longitude();
                sim.scheduled[i] = day + time.arrivalSeconds();
                long dwell = Math.max(0, time.departureSeconds() - time.arrivalSeconds());
                if (i == 0) {
                    sim.arrive[i] = day + time.departureSeconds() + Math.round(delay);
                    sim.depart[i] = sim.arrive[i];
                } else {
                    long planned = Math.max(1, time.arrivalSeconds() - times.get(i - 1).departureSeconds());
                    double factor = Math.exp(random.nextGaussian() * options.runningTimeSpread());
                    sim.arrive[i] = sim.depart[i - 1] + Math.max(1, Math.round(planned * factor));
                    sim.depart[i] = sim.arrive[i] + (i == n - 1 ? 0 : dwell);
                }
            }
            sim.firstStopId = sim.stopIds[0];
            sim.lastStopId = sim.stopIds[n - 1];
            sim.start = sim.depart[0];
            sim.end = sim.arrive[n - 1];
            return sim;
        }

        SimulatedPosition positionAt(long t) {
            int n = stopIds.length;
            for (int i = 1; i < n; i++) {
                if (t < arrive[i]) {
                    if (t <= depart[i - 1]) {
                        return still(i - 1, i);
                    }
                    double fraction = (double) (t - depart[i - 1]) / (arrive[i] - depart[i - 1]);
                    double la = lat[i - 1] + (lat[i] - lat[i - 1]) * fraction;
                    double lo = lon[i - 1] + (lon[i] - lon[i - 1]) * fraction;
                    double metres = Geo.metres(lat[i - 1], lon[i - 1], lat[i], lon[i]);
                    return new SimulatedPosition(la, lo, Geo.bearing(lat[i - 1], lon[i - 1], lat[i], lon[i]),
                            metres / (arrive[i] - depart[i - 1]));
                }
            }
            return still(n - 1, n - 1);
        }

        private SimulatedPosition still(int at, int next) {
            int from = next == at ? Math.max(0, at - 1) : at;
            int to = next == at ? at : next;
            double bearing = from == to ? 0 : Geo.bearing(lat[from], lon[from], lat[to], lon[to]);
            return new SimulatedPosition(lat[at], lon[at], bearing, 0);
        }
    }
}
