"""Check that increasing actor capacity preserves the trained policy at initialization."""

import unittest

import torch

from neural.learn import Network, export
from neural.widen import widen


class WidenTests(unittest.TestCase):
    def test_residual_and_two_layer(self):
        torch.set_num_threads(1)
        for blocks in (0, 3):
            with self.subTest(blocks=blocks):
                source = Network((3, 9, 5), 12, blocks)
                initial = export(source)
                rng = torch.get_rng_state()
                target = widen(source, 32, 26503)
                self.assertTrue(torch.equal(rng, torch.get_rng_state()))
                self.assertEqual(export(target), export(widen(source, 32, 26503)))
                self.assertNotEqual(export(target), export(widen(source, 32, 26504)))
                self.assertEqual(export(source), initial)
                self.assertGreater(target.actor_size(), source.actor_size())
                states = torch.randn(128, 9)
                expected, _ = source(states)
                scores, _ = target(states)
                torch.testing.assert_close(scores, expected)
                self.assertTrue(torch.equal(scores.argmax(1), expected.argmax(1)))
                scores.square().mean().backward()
                self.assertGreater(target.actor.weight.grad[:, 12:].abs().sum().item(), 0)

    def test_size_limits(self):
        for blocks, widest in ((0, 2048), (3, 4096)):
            source = Network((3, 9, 5), 12, blocks)
            for width in (9, 12, widest + 1):
                with self.assertRaises(ValueError):
                    widen(source, width, 1)


if __name__ == "__main__":
    unittest.main()
