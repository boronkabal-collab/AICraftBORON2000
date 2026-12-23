import unittest
from virtual_test_controller import validate_virtual_inputs
class SneakTests(unittest.TestCase):
 def test_combo_both_key_orders(self):
  for keys in (['sneak','attack'],['attack','sneak']):
   validate_virtual_inputs([dict(tick=10,keys=keys,hold_ticks=1)])
 def test_hold_modifier_and_separate_attack(self):
  validate_virtual_inputs([dict(tick=1,keys=['sneak'],hold_ticks=40),dict(tick=10,keys=['attack'],hold_ticks=1)])
 def test_unimplemented_actions_not_silently_accepted(self):
  for keys,hold in ((['jump'],1),(['use'],20),(['attack'],20)):
   with self.assertRaises(ValueError):validate_virtual_inputs([dict(tick=1,keys=keys,hold_ticks=hold)])
