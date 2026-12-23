"""Reject definite fixture assertions that manufacture their own success."""
import re

def validate_fixture_source(source):
 errors=[]
 # Cleanup must observe production expiry, not fixture-owned deletion.
 if re.search(r'\.discard\s*\(\s*\)\s*;\s*\w+\.measure\s*\(\s*"(?:clean|cleanup)"',source):
  errors.append('Cleanup assertion immediately follows fixture discard; observe production cleanup before fixture teardown')
 if re.search(r'\.measure\s*\(\s*"[^"]*(?:visible|visibility)[^"]*"[^;]*allMatch\s*\(\s*Entity::isAlive',source):
  errors.append('Entity existence is not visual evidence; require nonempty scene output through the simulated render sink')
 if errors:raise ValueError('; '.join(errors))
