import math
import unittest
from dataclasses import replace

from simulation.geometry import BlindZone, cumulative_distances, synthetic_hairpin


class RoadGeometryTests(unittest.TestCase):
    def setUp(self):
        self.road = synthetic_hairpin()
        self.zone = self.road.blind_zone

    def test_reference_length_and_order(self):
        self.assertAlmostEqual(self.road.length_m, 240 + 30 * math.pi)
        self.assertEqual(self.road.stations_m[0], 0)
        for start, end in zip(self.road.stations_m, self.road.stations_m[1:]):
            self.assertGreater(end, start)
            self.assertLessEqual(end - start, 1 + 1e-12)

    def test_cumulative_distances_on_analytic_straights(self):
        points = ((0, 0), (3, 4), (3, 2), (-1, 2))
        self.assertEqual(cumulative_distances(points), (0, 5, 7, 11))

    def test_hairpin_chord_length(self):
        distances = cumulative_distances(self.road.coordinates)
        expected = 240 + 96 * 60 * math.sin(math.pi / 192)
        self.assertAlmostEqual(distances[-1], expected)
        self.assertLess(distances[-1], self.road.length_m)
        self.assertLess(self.road.length_m - distances[-1], 0.005)

    def test_position_interpolation_on_both_arms(self):
        self.assertEqual(self.road.position_at(0), (-120, 0))
        self.assertEqual(self.road.position_at(39.5), (-80.5, 0))
        east, north = self.road.position_at(self.zone.exit_m + 39.5)
        self.assertAlmostEqual(east, -39.5)
        self.assertEqual(north, 60)
        self.assertEqual(self.road.position_at(self.road.length_m), (-120, 60))

    def test_position_interpolation_on_arc(self):
        apex = self.road.position_at(120 + 15 * math.pi)
        self.assertAlmostEqual(apex[0], 30)
        self.assertAlmostEqual(apex[1], 30)
        first_edge_midpoint = self.road.position_at(120 + 30 * math.pi / 192)
        self.assertAlmostEqual(first_edge_midpoint[0], 15 * math.sin(math.pi / 96))
        self.assertAlmostEqual(first_edge_midpoint[1], 15 * (1 - math.cos(math.pi / 96)))

    def test_closed_curve_boundaries(self):
        self.assertEqual(self.zone.entry_m, 120)
        self.assertAlmostEqual(self.zone.exit_m, 120 + 30 * math.pi)
        self.assertEqual(self.road.position_at(self.zone.entry_m), (0, 0))
        self.assertEqual(self.road.position_at(self.zone.exit_m), (0, 60))
        self.assertTrue(self.zone.contains(self.zone.entry_m))
        self.assertTrue(self.zone.contains(self.zone.exit_m))
        self.assertFalse(self.zone.contains(math.nextafter(self.zone.entry_m, -math.inf)))
        self.assertFalse(self.zone.contains(math.nextafter(self.zone.exit_m, math.inf)))

    def test_invalid_coordinates(self):
        for points in ((), ((1, 2),), ((1, 2), (1, 2)), ((1, 2), (math.nan, 0)),
                       ((1, 2), (1, 2, 3)), ((1e308, 0), (-1e308, 0))):
            with self.subTest(points=points), self.assertRaises(ValueError):
                cumulative_distances(points)

    def test_invalid_stations_zone_and_allowance(self):
        for fields in (
            {"stations_m": ()},
            {"stations_m": (1, *self.road.stations_m[1:])},
            {"stations_m": (0, 0, *self.road.stations_m[2:])},
            {"stations_m": (*self.road.stations_m[:-1], math.inf)},
            {"blind_zone": BlindZone("bad", -1, 120)},
            {"blind_zone": BlindZone("bad", 120, 120)},
            {"blind_zone": BlindZone("bad", 120, self.road.length_m + 1)},
            {"map_error_m": -1},
        ):
            with self.subTest(fields=fields.keys()), self.assertRaises(ValueError):
                replace(self.road, **fields)

    def test_out_of_range_station_rejected(self):
        for station in (-0.01, self.road.length_m + 0.01, math.inf, -math.inf, math.nan):
            with self.subTest(station=station), self.assertRaises(ValueError):
                self.road.position_at(station)

    def test_deterministic_fixture_and_digest(self):
        another = synthetic_hairpin()
        self.assertEqual(self.road, another)
        self.assertRegex(self.road.digest, r"^[a-f0-9]{64}$")
        self.assertEqual(self.road.digest, another.digest)
        self.assertNotEqual(self.road.digest, replace(self.road, version="2").digest)
        self.assertEqual(self.road.units, "m")
        self.assertEqual(self.road.frame, "local_east_north")
        self.assertEqual(self.road.directions, (1, -1))
