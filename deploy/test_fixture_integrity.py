import unittest
from engineering_fixture_integrity import validate_fixture_source
class IntegrityTests(unittest.TestCase):
 def test_manufactured_cleanup_rejected(self):
  with self.assertRaises(ValueError):validate_fixture_source('target.discard();p.measure("cleanup",target.isRemoved());')
 def test_fake_visibility_rejected(self):
  with self.assertRaises(ValueError):validate_fixture_source('probe.measure("flight_visible",q.parts.stream().allMatch(Entity::isAlive));')
 def test_observe_before_teardown(self):
  validate_fixture_source('p.measure("cleanup",parts.isEmpty());target.discard();')
