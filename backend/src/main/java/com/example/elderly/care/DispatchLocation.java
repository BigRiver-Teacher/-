package com.example.elderly.care;

import com.example.elderly.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.example.elderly.care.CareAccess.*;

@Service
@RequiredArgsConstructor
public class DispatchLocation {
    static final String FAMILY_CONSENT = "DISPATCH_LOCATION";
    private static final Set<String> TRAVEL_NODES = Set.of("VERIFY", "HANDLE");
    private static final int TTL_SECONDS = 45;
    private final CareAccess access;

    public record Session(UUID sessionId, int dispatchVersion) {}
    public record Fix(UUID sessionId, int dispatchVersion, Double longitude, Double latitude,
                      Double accuracyM, Long measuredMs) {}
    public record Destination(String address, Double longitude, Double latitude) {}
    public record Position(String status, Double longitude, Double latitude, Double accuracyM,
                           Instant updatedAt, Instant expiresAt, String coordinateSystem) {}

    static boolean enRouteScope(Map<String,Object> alarm) {
        return alarm.get("responded_at") != null && alarm.get("arrived_at") == null
            && TRAVEL_NODES.contains(str(alarm, "workflow_node"));
    }

    static boolean canNavigate(Actor actor, Map<String,Object> alarm) {
        return actor.worker() && number(alarm, "owner_user_id") == actor.id()
            && alarm.get("arrived_at") == null
            && ("WAIT".equals(alarm.get("workflow_node")) || enRouteScope(alarm));
    }

    private Map<String,Object> alert(long id, boolean lock) {
        return access.one("""
            SELECT id,elder_id,owner_user_id,dispatch_version,workflow_node,responded_at,arrived_at
            FROM alert WHERE id=? AND workflow_node IS NOT NULL AND is_deleted=0 AND archived_at IS NULL
            """ + (lock ? " FOR UPDATE" : ""), id);
    }

    private void requireOwner(Actor actor, Map<String,Object> alarm) {
        allow(actor.worker() && number(alarm, "owner_user_id") == actor.id());
        access.require(actor, number(alarm, "elder_id"));
    }

    private Map<String,Object> ownedSession(long id, UUID session, int version) {
        check(session != null && version > 0, "无效的位置共享会话");
        var actor = access.actor();
        var alarm = alert(id, true);
        requireOwner(actor, alarm);
        state(number(alarm, "dispatch_version") == version && enRouteScope(alarm));
        return alarm;
    }

    @Transactional
    public void start(long id, Session session) {
        var alarm = ownedSession(id, session.sessionId(), session.dispatchVersion());
        var previous = access.find("SELECT session_id,active,expires_at FROM care_dispatch_location WHERE alert_id=?", id);
        String sessionId = session.sessionId().toString();
        var at = now();
        if (sessionId.equals(str(previous,"session_id"))) {
            state(number(previous,"active") == 1 && time(previous,"expires_at").isAfter(at));
            return;
        }
        access.db.update("""
            INSERT INTO care_dispatch_location(alert_id,dispatch_version,owner_user_id,session_id,expires_at)
            VALUES(?,?,?,?,?)
            ON DUPLICATE KEY UPDATE dispatch_version=?,owner_user_id=?,session_id=?,expires_at=?,
                active=1,longitude=NULL,latitude=NULL,accuracy_m=NULL,measured_ms=NULL,updated_at=NULL
            """, id, session.dispatchVersion(), number(alarm,"owner_user_id"), sessionId, at.plusSeconds(TTL_SECONDS),
            session.dispatchVersion(), number(alarm,"owner_user_id"), sessionId, at.plusSeconds(TTL_SECONDS));
    }

    @Transactional
    public void publish(long id, Fix fix) {
        var alarm = ownedSession(id, fix.sessionId(), fix.dispatchVersion());
        check(valid(fix.longitude(), -180, 180) && valid(fix.latitude(), -90, 90)
                && valid(fix.accuracyM(), 0, 500) && fix.accuracyM() > 0, "定位坐标或精度无效");
        long currentMs = Instant.now().toEpochMilli();
        check(fix.measuredMs() != null && fix.measuredMs() >= currentMs - 15000 && fix.measuredMs() <= currentMs + 5000,
                "定位样本已过期或设备时间不准确");
        var row = access.find("""
            SELECT active,expires_at,measured_ms,updated_at FROM care_dispatch_location
            WHERE alert_id=? AND owner_user_id=? AND dispatch_version=? AND session_id=?
            """,id,number(alarm,"owner_user_id"),fix.dispatchVersion(),fix.sessionId().toString());
        var at = now();
        state(number(row,"active") == 1 && time(row,"expires_at").isAfter(at));
        if (row.get("measured_ms") != null && fix.measuredMs() <= number(row,"measured_ms")) return;
        if (row.get("updated_at") != null && time(row,"updated_at").plusSeconds(5).isAfter(at))
            throw new BusinessException(429, "位置更新过于频繁，请稍后重试");
        access.db.update("""
            UPDATE care_dispatch_location SET longitude=?,latitude=?,accuracy_m=?,measured_ms=?,updated_at=?,expires_at=?
            WHERE alert_id=?
            """,fix.longitude(),fix.latitude(),fix.accuracyM(),fix.measuredMs(),at,at.plusSeconds(TTL_SECONDS),id);
    }

    @Transactional
    public void stop(long id, Session session) {
        check(session.sessionId() != null && session.dispatchVersion() > 0, "无效的位置共享会话");
        var actor = access.actor();
        var alarm = alert(id, true);
        requireOwner(actor, alarm);
        access.db.update("""
            UPDATE care_dispatch_location SET active=0,longitude=NULL,latitude=NULL,accuracy_m=NULL,measured_ms=NULL,updated_at=NULL
            WHERE alert_id=? AND dispatch_version=? AND owner_user_id=? AND session_id=?
            """,id,session.dispatchVersion(),actor.id(),session.sessionId().toString());
    }

    boolean canRead(Actor actor, long elder) {
        return actor.resident() || actor.role().equals("supervisor")
            || (actor.family() && access.consent(elder, actor.id(), FAMILY_CONSENT));
    }

    public Position read(long id) {
        var actor = access.actor();
        var alarm = alert(id, false);
        long elder = number(alarm,"elder_id");
        access.require(actor, elder);
        allow(canRead(actor, elder) || actor.worker() && actor.id() == number(alarm,"owner_user_id"));
        return snapshot(id);
    }

    Position snapshot(long id) {
        var alarm = access.find("""
            SELECT a.workflow_node,a.responded_at,a.arrived_at,s.active,s.updated_at,s.expires_at,
                s.longitude,s.latitude,s.accuracy_m
            FROM alert a
            LEFT JOIN care_dispatch_location s ON s.alert_id=a.id AND s.owner_user_id=a.owner_user_id
                AND s.dispatch_version=a.dispatch_version
            LEFT JOIN user u ON u.id=a.owner_user_id AND u.deleted=0 AND u.status='active' AND u.role='caregiver'
            WHERE a.id=? AND a.is_deleted=0 AND a.archived_at IS NULL AND u.id IS NOT NULL
            """,id);
        if (!enRouteScope(alarm)) return status("ENDED");
        if (number(alarm,"active") != 1) return status("OFF");
        var expiry = time(alarm,"expires_at").atZone(ZONE).toInstant();
        if (!expiry.isAfter(Instant.now())) return status("EXPIRED");
        if (alarm.get("updated_at") == null) return status("LOCATING");
        return new Position("LIVE",decimal(alarm,"longitude"),decimal(alarm,"latitude"),decimal(alarm,"accuracy_m"),
            time(alarm,"updated_at").atZone(ZONE).toInstant(),expiry,"WGS84");
    }

    Destination destination(long elder) {
        var place = access.one("""
            SELECT e.address,d.gcj_longitude,d.gcj_latitude FROM elder e
            LEFT JOIN care_navigation_destination d ON d.elder_id=e.id AND BINARY d.address_snapshot=BINARY TRIM(e.address)
            WHERE e.id=? AND e.deleted=0
            """,elder);
        return new Destination(str(place,"address").trim(),decimal(place,"gcj_longitude"),decimal(place,"gcj_latitude"));
    }

    @Transactional
    public void setDestination(long id, Destination destination) {
        var actor = access.actor();
        allow(actor.privileged());
        long elder = number(alert(id, false),"elder_id");
        access.lock(elder);
        access.require(actor,elder);
        String address = required(destination.address(),500);
        state(address.equals(destination(elder).address()));
        if (destination.longitude() == null && destination.latitude() == null) {
            access.db.update("DELETE FROM care_navigation_destination WHERE elder_id=?",elder);
        } else {
            check(valid(destination.longitude(), -180,180) && valid(destination.latitude(), -90,90),"请输入有效的高德 GCJ-02 经纬度");
            access.db.update("""
                INSERT INTO care_navigation_destination(elder_id,address_snapshot,gcj_longitude,gcj_latitude)
                VALUES(?,?,?,?) ON DUPLICATE KEY UPDATE address_snapshot=?,gcj_longitude=?,gcj_latitude=?
                """,elder,address,destination.longitude(),destination.latitude(),address,destination.longitude(),destination.latitude());
        }
        access.audit(actor,"更新导航落点","老人 #"+elder);
    }

    void clear(long id) {
        access.db.update("DELETE FROM care_dispatch_location WHERE alert_id=?",id);
    }

    @Scheduled(fixedDelay = 15000)
    public void purgeExpired() {
        access.db.update("""
            UPDATE care_dispatch_location SET longitude=NULL,latitude=NULL,accuracy_m=NULL,measured_ms=NULL,updated_at=NULL
            WHERE expires_at<=? AND updated_at IS NOT NULL
            """,now());
        access.db.update("DELETE FROM care_dispatch_location WHERE expires_at<=?",now().minusMinutes(5));
    }

    private static boolean valid(Double value, double min, double max) {
        return value != null && Double.isFinite(value) && value >= min && value <= max;
    }

    private static Double decimal(Map<String,Object> row, String key) {
        return row.get(key) instanceof Number n ? n.doubleValue() : null;
    }

    private static Position status(String status) {
        return new Position(status,null,null,null,null,null,null);
    }
}
