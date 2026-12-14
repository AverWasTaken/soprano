"""A final saved region can differ from the dry geometry used to select the trip."""

import unittest
try:
    import numpy as np
except ImportError:
    np = None

if np is not None:
    from .reference.expedition import Trip, differences, tagged
    from .reference.terrain import graph, material
    from .reference.outside import PASSABLE, audit_endpoints


@unittest.skipIf(np is None, "The terrain extractor requires NumPy")
class OutdoorAuditTest(unittest.TestCase):
    def setUp(self):
        self.name = "test"
        self.ends = {"run": ((0, 0), (2, 0))}
        self.fixed = {(0, 0): 87, (1, 0): 87, (2, 0): 87}

    def test_clear_original_site_can_gain_non_solid_plants(self):
        self.assertIn("leaf_litter", PASSABLE)
        for name in ("oak_leaves", "oak_log", "water", "lava"):
            self.assertNotIn(name, PASSABLE)
        self.assertEqual(audit_endpoints(self, self.ends, self.fixed, self.fixed, set(self.fixed)), [])
        self.assertEqual(audit_endpoints(self, self.ends, self.fixed, self.fixed, {(2, 0)}), ["run@0,0"])

    def test_height_change_or_blockage_still_fails_at_the_original_site(self):
        for bad in (None, 86, 88):
            live = self.fixed.copy()
            if bad is None:
                del live[(0, 0)]
            else:
                live[0, 0] = bad
            with self.assertRaisesRegex(ValueError, "changed or blocked"):
                audit_endpoints(self, self.ends, self.fixed, live, set(live))

    def test_a_disconnected_route_still_fails(self):
        live = self.fixed.copy()
        del live[(1, 0)]
        with self.assertRaisesRegex(ValueError, "No dry surface path"):
            audit_endpoints(self, self.ends, self.fixed, live, set(live))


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
