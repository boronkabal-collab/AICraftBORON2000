"""Memory admission for the Linux engineering queue. Never sleeps or stops a job."""
import math
import re
import time
from pathlib import Path


def memory_sample(proc=Path('/proc'), cgroups=Path('/sys/fs/cgroup')):
    """Return available MiB on the host and in this service, plus memory PSI."""
    host = re.search(r'^MemAvailable:\s+(\d+) kB$', (proc / 'meminfo').read_text(), re.M)
    psi = re.search(r'^some avg10=([0-9.]+) ', (proc / 'pressure/memory').read_text(), re.M)
    path = re.search(r'^0::(/.*)$', (proc / 'self/cgroup').read_text(), re.M)
    if not host or not psi or not path or '..' in Path(path[1]).parts:
        raise ValueError('Missing Linux memory counters')
    service = cgroups / path[1].lstrip('/')
    # Include the agent, its model processes, helpers and compiler together.
    maximum_raw = (service / 'memory.max').read_text().strip()
    maximum = None if maximum_raw == 'max' else int(maximum_raw)
    current = int((service / 'memory.current').read_text())
    pressure = float(psi[1])
    if (maximum is not None and maximum <= 0) or current < 0 or not 0 <= pressure <= 100:
        raise ValueError('Invalid Linux memory counters')
    available = int(host[1]) // 1024
    return available, available if maximum is None else max(0, maximum - current) // 1048576, pressure


class MemoryGate:
    def __init__(self, config, log, *, sample=memory_sample, clock=time.monotonic):
        self.sample = sample
        self.clock = clock
        self.log = log
        self.host_min = int(config.get('min_available_mib', 1536))
        self.service_min = int(config.get('min_service_free_mib', 768))
        self.per_active = int(config.get('extra_per_active_mib', 64))
        self.max_psi = float(config.get('max_pressure_avg10', 5))
        self.spacing = float(config.get('start_interval_seconds', 15))
        self.recovery = float(config.get('recovery_seconds', 10))
        if (min(self.host_min, self.service_min) <= 0 or self.per_active < 0
                or not 0 < self.max_psi <= 100 or not 0 < self.spacing <= 3600
                or not 0 <= self.recovery <= 3600):
            raise ValueError('Invalid memory_admission settings')
        self.next_start = -math.inf
        self.blocked = False
        self.healthy_since = None
        self.last_event = None

    def _report(self, reason, active, **counters):
        if reason == self.last_event:
            return
        try:
            self.log('memory_admission', reason=reason, active=active, **counters)
        except OSError:
            return  # Diagnostics must not change the admission decision.
        self.last_event = reason

    def started(self):
        self.next_start = self.clock() + self.spacing

    def allow(self, active_count):
        now = self.clock()
        if now < self.next_start:
            return False
        reserve = active_count * self.per_active
        counters = {}
        try:
            available, free, psi = self.sample()
        except (OSError, ValueError):
            reason = 'metrics_unavailable'
        else:
            counters = dict(available_mib=available, service_free_mib=free, pressure_avg10=psi)
            if available < self.host_min + reserve:
                reason = 'host_memory'
            elif free < self.service_min + reserve:
                reason = 'service_memory'
            elif psi >= self.max_psi:
                reason = 'memory_pressure'
            else:
                reason = None
        if reason:
            self.blocked = True
            self.healthy_since = None
            self._report(reason, active_count, **counters)
            return False
        if self.blocked:
            if self.healthy_since is None:
                self.healthy_since = now
            if now - self.healthy_since < self.recovery:
                return False
            self.blocked = False
        self._report('ready', active_count, **counters)
        return True
