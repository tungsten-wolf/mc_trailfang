"""Geometry at the last complete tick BEFORE damage, never a hit-validation claim."""
import math
from collections import deque


def xyz(row):
    return tuple(float(row[k]) for k in "xyz")


def closing(first, last):
    """Split center distance change, averaging player-first and wolf-first orders."""
    p0, w0 = first
    p1, w1 = last
    delta = math.dist(p0, w0) - math.dist(p1, w1)
    cross = math.dist(p0, w1) - math.dist(p1, w0)
    return round((delta + cross) / 2, 3), round((delta - cross) / 2, 3)


def along(origin, direction, low, high, reach):
    near, far = 0.0, reach
    for start, step, a, b in zip(origin, direction, low, high):
        if abs(step) < 1e-10:
            if not a <= start <= b:
                return False
            continue
        left, right = (a - start) / step, (b - start) / step
        near = max(near, min(left, right))
        far = min(far, max(left, right))
        if near > far:
            return False
    return True


def sight(player, wolf):
    x, y, z = xyz(player)
    wx, wy, wz = xyz(wolf)
    half = float(wolf["bodyWidth"]) / 2
    height = float(player.get("bodyHeight") or 1.8)
    eyes = .4 if height < 1 else 1.27 if height < 1.57 or player.get("sneak") == "true" else 1.62
    eye = x, y + eyes, z
    low = wx - half, wy, wz - half
    high = wx + half, wy + float(wolf["bodyHeight"]), wz + half
    gap = math.hypot(*(max(a-v, v-b, 0) for v, a, b in zip(eye, low, high)))
    yaw, pitch = map(math.radians, (float(player["yaw"]), float(player["pitch"])))
    direction = -math.sin(yaw)*math.cos(pitch), -math.sin(pitch), math.cos(yaw)*math.cos(pitch)
    reach = 4.5 if (player.get("hand") or "").endswith("_SPEAR") else 3.0
    return dict(gap=round(gap, 3), aim=along(eye, direction, low, high, reach),
                los=wolf.get("los") == "true", floor=wolf.get("support") or "-",
                ground=wolf.get("ground") == "true", intent=wolf.get("intent") or "-",
                wait=int(wolf["biteWait"]) if wolf.get("biteWait") else None)


class Contact:
    """Per-wolf sliding window. A missing sample invalidates movement estimates."""
    def __init__(self):
        self.samples = deque(maxlen=6)

    def add(self, tick, player, wolf):
        if self.samples and self.samples[-1][0] + 1 != tick:
            self.samples.clear()
        self.samples.append((tick, player, wolf))

    def event(self, tick, kind):
        result = dict(tick=tick, event=kind)
        if not self.samples or self.samples[-1][0] != tick - 1:
            return result
        _, player, wolf = self.samples[-1]
        if not all(player.get(key) for key in ("yaw", "pitch", "x", "y", "z")):
            return result
        if not all(wolf.get(key) for key in ("bodyWidth", "bodyHeight", "x", "y", "z")):
            return result
        result.update(sight(player, wolf))
        if len(self.samples) == self.samples.maxlen:
            _, p, w = self.samples[0]
            if all(r.get(k) for r in (p, w) for k in "xyz"):
                result["player"], result["wolf"] = closing((xyz(p), xyz(w)), (xyz(player), xyz(wolf)))
        return result


def exchange(events):
    """Unanswered hits, with no time cutoff. Different from a 28-tick combo."""
    longest, current = [], []
    for tick, kind in events:
        if kind == "bite":
            current = []
        elif kind == "direct":
            current.append(tick)
            if len(current) > len(longest):
                longest = current
    return longest, current


def describe(history):
    lines = []
    for row in history:
        label = "물기" if row["event"] == "bite" else "직격"
        prefix = f'  {row["tick"]}틱 {label}'
        if "gap" not in row:
            lines.append(prefix + " · 직전 표본 없음")
            continue
        aim = "교차" if row["aim"] else "빗나감"
        state = "접지" if row["ground"] else "비접지"
        move = (f' · 거리 감소 나 {row["player"]:+.2f} / 늑대 {row["wolf"]:+.2f}'
                if "player" in row else "")
        lines.append(f'{prefix} · 눈–몸 {row["gap"]:.2f} · 조준선 {aim} · {row["floor"]} {state}{move}')
    return lines
