"""Translate sustained live motion clues into reviewable warning episodes."""
from dataclasses import dataclass
import math


WARNING_DWELL_NS = 300_000_000
NORMAL_DWELL_NS = 1_000_000_000


@dataclass
class _PersonWarning:
    last_seen_ns: int
    start_ns: int | None = None
    start_frame: int = 0
    last_evidence_ns: int | None = None
    evidence_count: int = 0
    normal_since_ns: int | None = None
    episode_id: str | None = None

    def clear_pending(self):
        self.start_ns = None
        self.last_evidence_ns = None
        self.evidence_count = 0


class LiveWarningEpisodes:
    def __init__(self, analysis_fps):
        self.fps = analysis_fps
        self.max_gap_ns = 2.5e9 / analysis_fps
        self.epoch = None
        self.people = {}
        # The formal pipeline has its own event counter. Leave those IDs intact.
        self.next_warning_id = 1_000_000_001

    def observe(self, analysis, ts):
        if self.epoch != analysis.epoch:
            self.epoch = analysis.epoch
            self.people.clear()
        pts = analysis.capture_pts_ns
        tick = int(pts * self.fps / 1e9 + 1e-6)
        confirmed, suspected = [], []

        for event in analysis.new_events:
            person_id = event['logical_person_id']
            history = self.people.setdefault(person_id, _PersonWarning(pts))
            if history.episode_id is None:
                history.episode_id = f'e{self.epoch}-f{event["event_id"]}'
            confirmed.append({**event, 'episode_id': history.episode_id})

        visible = {person.logical_person_id for person in analysis.persons}
        for person_id in self.people.keys() - visible:
            history = self.people[person_id]
            history.clear_pending()
            history.normal_since_ns = None
            if pts - history.last_seen_ns > max(2_000_000_000, 3 * self.max_gap_ns):
                del self.people[person_id]

        for person in analysis.persons:
            person_id = person.logical_person_id
            if person_id not in self.people and not person.motion_warning:
                continue
            history = self.people.setdefault(person_id, _PersonWarning(pts))
            if pts - history.last_seen_ns > self.max_gap_ns:
                history.clear_pending()
                history.normal_since_ns = None
            history.last_seen_ns = pts
            if not person.motion_warning or person.confirmed_event_id is not None:
                history.clear_pending()
                if person.observed_normal and person.confirmed_event_id is None:
                    if history.normal_since_ns is None:
                        history.normal_since_ns = pts
                    elif pts - history.normal_since_ns >= NORMAL_DWELL_NS:
                        del self.people[person_id]
                else:
                    history.normal_since_ns = None
                continue

            history.normal_since_ns = None
            if history.episode_id is not None:
                continue
            if history.start_ns is None:
                history.start_ns, history.start_frame = pts, tick
            if person.motion_warning_evidence and pts != history.last_evidence_ns:
                history.last_evidence_ns = pts
                history.evidence_count += 1
            if (pts - history.start_ns < WARNING_DWELL_NS or history.evidence_count < 2
                    or pts - history.last_evidence_ns > self.max_gap_ns):
                continue

            event_id = self.next_warning_id
            self.next_warning_id += 1
            history.episode_id = f'e{self.epoch}-w{event_id}'
            warning = {'type': 'suspected_fall', 'epoch': self.epoch, 'event_id': event_id,
                       'person_id': person_id, 'start_frame': history.start_frame,
                       'warning_frame': tick, 'ts': ts, 'episode_id': history.episode_id}
            score = person.confidence
            if (person.model_state in ('fallen', 'falling') and score is not None
                    and math.isfinite(score) and 0 <= score <= 1):
                warning['confidence'] = score
            suspected.append(warning)
        return suspected, confirmed
