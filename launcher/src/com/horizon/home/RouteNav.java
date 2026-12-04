package com.horizon.home;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Car: a destination and route of Horizon's own, drawn on the home-screen map. Google Maps does not
 * share its route, so Horizon looks the address up itself (OpenStreetMap Nominatim, no key) and asks
 * the free OSRM router for the road route; the same destination is then handed to Google Maps for
 * the spoken navigation. Light personal use only, one request at a time, with a real User-Agent.
 */
final class RouteNav {
    static final String UA = "HorizonHome-car/3.45 (personal Android launcher)";

    static final class Place {
        String name;
        double lat, lon;
        @Override public String toString() { return name; }
    }

    static final class Route {
        double[] pts;          // lat, lon, lat, lon, ...
        double meters, seconds;
    }

    /** Address search, near (lat, lon) when known. Runs on a background thread. */
    static List<Place> search(String q, double lat, double lon) throws Exception {
        StringBuilder u = new StringBuilder("https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&accept-language=nl&q=")
                .append(URLEncoder.encode(q, "UTF-8"));
        if (!Double.isNaN(lat)) {
            // prefer results around the car (not limited to it)
            u.append(String.format(Locale.ROOT, "&viewbox=%.4f,%.4f,%.4f,%.4f", lon - 1.5, lat + 1, lon + 1.5, lat - 1));
        }
        JSONArray a = new JSONArray(Http.get(u.toString(), UA));
        List<Place> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Place p = new Place();
            p.name = o.optString("display_name");
            p.lat = o.optDouble("lat");
            p.lon = o.optDouble("lon");
            if (!Double.isNaN(p.lat)) out.add(p);
        }
        return out;
    }

    /** Road route by car from (aLat, aLon) to (bLat, bLon). Runs on a background thread. */
    static Route route(double aLat, double aLon, double bLat, double bLon) throws Exception {
        String u = String.format(Locale.ROOT,
                "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
                aLon, aLat, bLon, bLat);
        JSONObject o = new JSONObject(Http.get(u, UA));
        JSONArray routes = o.optJSONArray("routes");
        if (routes == null || routes.length() == 0) return null;
        JSONObject r = routes.getJSONObject(0);
        JSONArray c = r.getJSONObject("geometry").getJSONArray("coordinates");
        Route out = new Route();
        out.pts = new double[c.length() * 2];
        for (int i = 0; i < c.length(); i++) {
            JSONArray p = c.getJSONArray(i);
            out.pts[i * 2] = p.getDouble(1);
            out.pts[i * 2 + 1] = p.getDouble(0);
        }
        out.meters = r.optDouble("distance");
        out.seconds = r.optDouble("duration");
        return out;
    }

    /** Shortest distance in metres from (lat, lon) to the route line (rough, fine for re-routing). */
    static double distanceTo(double[] pts, double lat, double lon) {
        double best = Double.MAX_VALUE;
        double k = Math.cos(Math.toRadians(lat));
        for (int i = 0; i + 3 < pts.length; i += 2) {
            double ax = pts[i + 1] * k, ay = pts[i], bx = pts[i + 3] * k, by = pts[i + 2];
            double px = lon * k, py = lat;
            double dx = bx - ax, dy = by - ay;
            double t = dx == 0 && dy == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)));
            double ex = ax + t * dx - px, ey = ay + t * dy - py;
            best = Math.min(best, Math.sqrt(ex * ex + ey * ey) * 111320);
        }
        return best;
    }
}
