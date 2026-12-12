"""A final saved region can differ from the dry geometry used to select the trip."""

import unittest
try:
    import numpy as np
except ImportError:
    np = None

if np is not None:
    from .reference.expedition import Trip, differences, tagged
    from .reference.terrain import graph, material


@unittest.skipIf(np is None, "The terrain extractor requires NumPy")
class TerrainAuditTest(unittest.TestCase):
    def setUp(self):
        # A dry bridge across a void. Leave enough space for the graph's region margin.
        self.path = tuple((x, 31, 24) for x in range(25, 39))
        self.trip = Trip(self.path, 0, 0, 0, 0, 13)
        self.grid = np.zeros((64, 64, 64), dtype="u1")
        self.grid[25:39, 31, 23] = 1

    def audit(self):
        return differences(self.trip, self.grid, graph(self.grid.clip(max=2)))

    def test_diagnostics_leave_training_categories_intact(self):
        for name, expected in (("water", 3), ("lava", 4)):
            for entry in (name, {"id": "minecraft:"+name}, {"": name}):
                self.assertEqual(tagged(entry), expected)
                self.assertEqual(material(entry), 2)
        for name in ("cave_air", "stone", "unmodelled_block"):
            self.assertEqual(tagged(name), material(name))
        self.assertTrue(self.audit()["dry_route_after"])
        self.assertEqual(self.audit()["changed_cells"], 0)

    def test_water_blocks_the_selected_path_but_another_path_can_survive(self):
        self.grid[30, 31, 24] = 3
        result = self.audit()
        self.assertFalse(result["dry_route_after"])
        self.assertEqual(result["water_cells"], 1)
        self.assertEqual(result["changes"], "286,-40,287=water")
        self.grid[25:39, 32:34, 23] = 1
        result = self.audit()
        self.assertTrue(result["dry_route_after"])
        self.assertEqual(result["water_cells"], 1)

    def test_an_adjacent_change_can_remove_a_connection(self):
        self.grid[30, 32, 24] = 4
        result = self.audit()
        self.assertFalse(result["dry_route_after"])
        self.assertEqual(result["changed_cells"], 0)
        self.assertGreater(result["excluded_points"], 0)
