package com.ainexus.gateway.service;

import com.ainexus.gateway.common.BizException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.security.SecureRandom;
import java.util.*;

/** Snapshots eligibility once after the deadline; row locks serialize all finalization. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ActivityService {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final SecureRandom random = new SecureRandom();

    public record CreateRequest(String title, String description, String scope, List<Long> groupIds, List<Long> userIds,
                                LocalDateTime startTime, LocalDateTime endTime, LocalDateTime drawTime, Integer winnerCount) {}
    public record Person(Long id, String username) {}
    public record ActivityView(Long id, String title, String description, String scope, LocalDateTime startTime,
                               LocalDateTime endTime, LocalDateTime drawTime, Integer winnerCount, String status,
                               int participantCount, List<Person> winners, LocalDateTime snapshotAt, LocalDateTime archivedAt) {}
    private record Activity(Long id, String title, String description, String scope, LocalDateTime start, LocalDateTime end,
                            LocalDateTime draw, Integer count, LocalDateTime snapshot, LocalDateTime drawn, LocalDateTime archived) {}

    public ActivityView create(CreateRequest r) {
        LocalDateTime now = LocalDateTime.now();
        if (r == null || r.title() == null || r.title().isBlank() || r.title().trim().length() > 128 ||
            (r.description() != null && r.description().length() > 10000) ||
            !Set.of("ALL", "SPONSORS", "GROUPS", "USERS").contains(r.scope() == null ? "" : r.scope()) ||
            r.startTime() == null || r.endTime() == null || r.drawTime() == null ||
            r.startTime().isBefore(now) || !r.endTime().isAfter(r.startTime()) || r.drawTime().isBefore(r.endTime()) ||
            (r.winnerCount() != null && (r.winnerCount() < 1 || r.winnerCount() > 10000)))
            throw BizException.badRequest("invalid_activity", "Invalid activity fields or time ordering");
        List<Long> targets = "GROUPS".equals(r.scope()) ? r.groupIds() : "USERS".equals(r.scope()) ? r.userIds() : List.of();
        if (targets == null || (("GROUPS".equals(r.scope()) || "USERS".equals(r.scope())) && targets.isEmpty()) || targets.size() > 10000 || targets.stream().anyMatch(x -> x == null || x <= 0))
            throw BizException.badRequest("invalid_activity_targets", "Select valid targets");
        Set<Long> unique = new LinkedHashSet<>(targets);
        return transactions.execute(s -> {
            for (Long id : unique) {
                String table = "GROUPS".equals(r.scope()) ? "user_group" : "account";
                String active = "USERS".equals(r.scope()) ? " AND status=1" : "";
                Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE id=? AND deleted=0" + active, Integer.class, id);
                if (n == null || n == 0) throw BizException.badRequest("invalid_activity_targets", "Target does not exist: " + id);
            }
            GeneratedKeyHolder key = new GeneratedKeyHolder();
            jdbc.update(c -> { var p = c.prepareStatement("INSERT INTO activity(title,description,scope,start_time,end_time,draw_time,winner_count) VALUES(?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
                p.setString(1,r.title().trim()); p.setString(2,r.description()); p.setString(3,r.scope()); p.setTimestamp(4,Timestamp.valueOf(r.startTime())); p.setTimestamp(5,Timestamp.valueOf(r.endTime())); p.setTimestamp(6,Timestamp.valueOf(r.drawTime())); if (r.winnerCount()==null) p.setNull(7,java.sql.Types.INTEGER); else p.setInt(7,r.winnerCount()); return p; }, key);
            long id = Objects.requireNonNull(key.getKey()).longValue();
            unique.forEach(target -> jdbc.update("INSERT INTO activity_target(activity_id,target_id) VALUES(?,?)",id,target));
            return view(required(id, false));
        });
    }
    public List<ActivityView> list() { return listAdmin(false); }
    public List<ActivityView> listAdmin(boolean archived) {
        return jdbc.query("SELECT id FROM activity WHERE archived_at IS " + (archived ? "NOT NULL" : "NULL") + " ORDER BY id DESC", (rs,n) -> rs.getLong(1)).stream().map(id -> required(id,false)).filter(a -> (a.archived()!=null) == archived).map(this::view).toList();
    }
    public ActivityView get(long id) {
        Activity a = required(id,false);
        if (a.archived()!=null) throw BizException.notFound("activity_not_found", "Activity not found");
        return view(a);
    }
    public ActivityView getAdmin(long id) { return view(required(id,false)); }
    public ActivityView setArchived(long id, boolean archived) {
        return transactions.execute(s -> {
            Activity a = required(id,true);
            if ((a.archived()!=null) == archived)
                throw BizException.conflict(archived ? "activity_already_archived" : "activity_not_archived", archived ? "Activity already archived" : "Activity is not archived");
            jdbc.update("UPDATE activity SET archived_at=" + (archived ? "NOW()" : "NULL") + " WHERE id=?", id);
            return view(required(id,false));
        });
    }
    public List<Person> participants(long id) {
        Activity a = required(id,false);
        if (a.snapshot() == null) throw BizException.conflict("activity_not_finalized", "Participant list is available after snapshot");
        return people(id, false);
    }
    public ActivityView manualDraw(long id, List<Long> requested) {
        if (requested == null || requested.size() > 10000 || requested.stream().anyMatch(Objects::isNull) || new HashSet<>(requested).size()!=requested.size())
            throw BizException.badRequest("invalid_winners", "Select distinct participants");
        return transactions.execute(s -> {
            Activity a = required(id,true);
            if (a.archived()!=null) throw BizException.conflict("activity_archived", "Archived activity cannot be drawn");
            if (a.drawn()!=null) {
                if (new HashSet<>(people(id,true).stream().map(Person::id).toList()).equals(new HashSet<>(requested))) return view(a);
                throw BizException.conflict("activity_already_drawn", "Activity already drawn");
            }
            if (a.count()!=null || LocalDateTime.now().isBefore(a.draw())) throw BizException.conflict("activity_draw_unavailable", "Manual draw is not available");
            snapshot(a);
            Set<Long> eligible = new HashSet<>(eligibleForDraw(id).stream().map(Person::id).toList());
            if (!eligible.containsAll(requested) || (requested.isEmpty() && !eligible.isEmpty())) throw BizException.badRequest("invalid_winners", "Select enabled participants, or an empty list only when none are eligible");
            requested.forEach(user -> jdbc.update("UPDATE activity_participant SET winner=1 WHERE activity_id=? AND account_id=?",id,user));
            jdbc.update("UPDATE activity SET drawn_at=NOW() WHERE id=?",id);
            return view(required(id,false));
        });
    }
    @Scheduled(initialDelay=10000, fixedDelay=15000)
    public void compensate() {
        List<Long> ids = jdbc.query("SELECT id FROM activity WHERE archived_at IS NULL AND drawn_at IS NULL AND (snapshot_at IS NULL AND end_time<=NOW() OR winner_count IS NOT NULL AND draw_time<=NOW())", (rs,n)->rs.getLong(1));
        for (long id : ids) try { transactions.executeWithoutResult(s -> process(id)); } catch (Exception e) { log.error("Activity {} compensation failed",id,e); }
    }
    private void process(long id) {
        Activity a=required(id,true); LocalDateTime now=LocalDateTime.now();
        if (a.archived()!=null || a.drawn()!=null) return;
        if (!now.isBefore(a.end())) snapshot(a);
        if (a.count()!=null && !now.isBefore(a.draw())) {
            List<Person> candidates = new ArrayList<>(eligibleForDraw(id));
            Collections.shuffle(candidates,random);
            candidates.stream().limit(a.count()).forEach(p -> jdbc.update("UPDATE activity_participant SET winner=1 WHERE activity_id=? AND account_id=?",id,p.id()));
            jdbc.update("UPDATE activity SET drawn_at=NOW() WHERE id=?",id);
        }
    }
    private void snapshot(Activity a) {
        if (a.snapshot()!=null) return;
        // Source tables do not retain status/group history. When compensation is late this
        // is the state observed at snapshot time, not a reconstruction of the deadline.
        String filter = eligibilityFilter(a);
        String sql="INSERT INTO activity_participant(activity_id,account_id) SELECT ?,ac.id FROM account ac WHERE ac.status=1 AND ac.deleted=0 AND ac.create_time<=? AND "+filter;
        List<Object> args = new ArrayList<>();
        args.add(a.id());
        args.addAll(eligibilityArgs(a, a.end()));
        jdbc.update(sql, args.toArray());
        jdbc.update("UPDATE activity SET snapshot_at=NOW() WHERE id=?",a.id());
    }
    private String eligibilityFilter(Activity a) {
        return switch(a.scope()) {
            case "ALL" -> "1=1";
            case "SPONSORS" -> "EXISTS (SELECT 1 FROM sponsorship_order s WHERE s.account_id=ac.id AND s.status='PAID' AND s.paid_at<=?)";
            case "GROUPS" -> "EXISTS (SELECT 1 FROM user_group_member gm JOIN activity_target t ON t.target_id=gm.user_group_id AND t.activity_id=? JOIN user_group g ON g.id=gm.user_group_id AND g.deleted=0 WHERE gm.account_id=ac.id AND gm.create_time<=?)";
            case "USERS" -> "EXISTS (SELECT 1 FROM activity_target t WHERE t.activity_id=? AND t.target_id=ac.id)";
            default -> throw new IllegalStateException("Unknown activity scope");
        };
    }
    private List<Object> eligibilityArgs(Activity a, LocalDateTime cutoff) {
        return switch (a.scope()) {
            case "SPONSORS" -> List.of(cutoff, cutoff);
            case "GROUPS" -> List.of(cutoff, a.id(), cutoff);
            case "USERS" -> List.of(cutoff, a.id());
            case "ALL" -> List.of(cutoff);
            default -> throw new IllegalStateException("Unknown activity scope");
        };
    }
    private Activity required(long id, boolean lock) {
        List<Activity> rows=jdbc.query("SELECT * FROM activity WHERE id=?"+(lock?" FOR UPDATE":""),(rs,n)->new Activity(rs.getLong("id"),rs.getString("title"),rs.getString("description"),rs.getString("scope"),rs.getTimestamp("start_time").toLocalDateTime(),rs.getTimestamp("end_time").toLocalDateTime(),rs.getTimestamp("draw_time").toLocalDateTime(),(Integer)rs.getObject("winner_count"),time(rs.getTimestamp("snapshot_at")),time(rs.getTimestamp("drawn_at")),time(rs.getTimestamp("archived_at"))),id);
        if (rows.isEmpty()) throw BizException.notFound("activity_not_found","Activity not found"); return rows.get(0);
    }
    private static LocalDateTime time(Timestamp t) { return t==null?null:t.toLocalDateTime(); }
    private List<Person> eligibleForDraw(long id) {
        // Lock account rows so a concurrent disable cannot commit between validation and draw.
        return jdbc.query("SELECT a.id,a.username FROM activity_participant p JOIN account a ON a.id=p.account_id WHERE p.activity_id=? AND a.status=1 AND a.deleted=0 ORDER BY a.id FOR UPDATE", (rs,n)->new Person(rs.getLong(1),rs.getString(2)),id);
    }
    private List<Person> people(long id, boolean winners) {
        return jdbc.query("SELECT a.id,a.username FROM activity_participant p JOIN account a ON a.id=p.account_id WHERE p.activity_id=? AND "+(winners?"p.winner=1":"a.status=1 AND a.deleted=0")+" ORDER BY a.id",(rs,n)->new Person(rs.getLong(1),rs.getString(2)),id);
    }
    private ActivityView view(Activity a) {
        LocalDateTime now = LocalDateTime.now();
        String status=a.drawn()!=null?"DRAWN":now.isBefore(a.start())?"UPCOMING":now.isBefore(a.end())?"ACTIVE":a.snapshot()==null?"FINALIZING":"WAITING_DRAW";
        int count;
        if (a.snapshot()!=null) {
            count = Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM activity_participant WHERE activity_id=?",Integer.class,a.id()));
        } else if (!now.isBefore(a.start()) && now.isBefore(a.end())) {
            String sql = "SELECT COUNT(*) FROM account ac WHERE ac.status=1 AND ac.deleted=0 AND ac.create_time<=? AND " + eligibilityFilter(a);
            count = Objects.requireNonNull(jdbc.queryForObject(sql, Integer.class, eligibilityArgs(a, now).toArray()));
        } else {
            count = 0;
        }
        return new ActivityView(a.id(),a.title(),a.description(),a.scope(),a.start(),a.end(),a.draw(),a.count(),status,count,a.drawn()==null?List.of():people(a.id(),true),a.snapshot(),a.archived());
    }
}
