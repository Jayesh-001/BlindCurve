package com.blindcurve.backend.hazard;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

final class RoadShape {
    private static final double METRES_PER_DEGREE = Math.PI * 6_371_000 / 180;
    private final List<Point> points;
    private final List<Vertex> vertices;

    RoadShape(List<Point> points) {
        if (points == null || points.size() < 2 || points.size() > 1000
                || points.stream().anyMatch(p -> p == null || !ReportService.coordinate(p.latitude(), 90)
                                                || !ReportService.coordinate(p.longitude(), 180))) {
            throw ReportService.invalid();
        }
        Point origin = points.getFirst();
        if (Math.abs(origin.latitude()) > 85) {
            throw ReportService.invalid();
        }
        double eastPerDegree = METRES_PER_DEGREE * Math.cos(Math.toRadians(origin.latitude()));
        double station = 0;
        var projected = new ArrayList<Vertex>();
        for (Point point : points) {
            if (Math.abs(point.longitude() - origin.longitude()) > 180) {
                throw ReportService.invalid();
            }
            double east = (point.longitude() - origin.longitude()) * eastPerDegree;
            double north = (point.latitude() - origin.latitude()) * METRES_PER_DEGREE;
            if (Math.hypot(east, north) > 2000) {
                throw ReportService.invalid();
            }
            if (!projected.isEmpty()) {
                Vertex previous = projected.getLast();
                double chord = Math.hypot(east - previous.eastMeters(), north - previous.northMeters());
                if (chord <= 1e-6) {
                    throw ReportService.invalid();
                }
                station += chord;
            }
            projected.add(new Vertex(east, north, station));
        }
        this.points = List.copyOf(points);
        this.vertices = List.copyOf(projected);
    }

    static RoadShape fromWkt(String line) {
        var points = new ArrayList<Point>();
        for (String coordinate : line.substring("LINESTRING(".length(), line.length() - 1).split(",")) {
            String[] values = coordinate.strip().split(" +");
            points.add(new Point(Double.valueOf(values[0]), Double.valueOf(values[1])));
        }
        return new RoadShape(points);
    }

    String wkt() {
        return lineWkt(points);
    }

    String footprint(double from, double to) {
        if (from < 0 || to > length() + 1e-6 || from >= to) {
            throw ReportService.invalid();
        }
        to = Math.min(to, length());
        var section = new ArrayList<Point>();
        section.add(at(from));
        for (int i = 1; i < vertices.size() - 1; i++) {
            double station = vertices.get(i).stationMeters();
            if (station > from && station < to) {
                section.add(points.get(i));
            }
        }
        section.add(at(to));
        return lineWkt(section);
    }

    private Point at(double station) {
        for (int i = 1; i < vertices.size(); i++) {
            double to = vertices.get(i).stationMeters();
            if (station <= to) {
                double from = vertices.get(i - 1).stationMeters();
                double t = (station - from) / (to - from);
                Point a = points.get(i - 1);
                Point b = points.get(i);
                return new Point(a.longitude() + t * (b.longitude() - a.longitude()),
                        a.latitude() + t * (b.latitude() - a.latitude()));
            }
        }
        throw ReportService.invalid();
    }

    private static String lineWkt(List<Point> coordinates) {
        return coordinates.stream().map(p -> p.longitude() + " " + p.latitude())
                .collect(Collectors.joining(",", "LINESTRING(", ")"));
    }

    Point origin() { return points.getFirst(); }
    List<Vertex> vertices() { return vertices; }
    double length() { return vertices.getLast().stationMeters(); }

    record Point(Double longitude, Double latitude) {}
    record Vertex(double eastMeters, double northMeters, double stationMeters) {}
}
