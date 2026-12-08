package com.ainexus.gateway.service;

import com.ainexus.gateway.common.BizException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.jdbc.core.RowMapper;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ActivityServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ActivityService service = new ActivityService(jdbc, mock(TransactionTemplate.class));
    private ActivityService.CreateRequest request(String scope, LocalDateTime start, LocalDateTime end, LocalDateTime draw, Integer count, List<Long> ids) {
        return new ActivityService.CreateRequest("Title", "description", scope, ids, ids, start, end, draw, count);
    }
    @Test void rejectsInvalidTimesAndCountsBeforeWriting() {
        var future = LocalDateTime.now().plusHours(1);
        assertThrows(BizException.class, () -> service.create(request("ALL",future,future,future,1,List.of())));
        assertThrows(BizException.class, () -> service.create(request("ALL",future,future.plusHours(1),future,1,List.of())));
        assertThrows(BizException.class, () -> service.create(request("ALL",future,future.plusHours(1),future.plusHours(2),0,List.of())));
        verifyNoInteractions(jdbc);
    }
    @Test void rejectsEmptyOrInvalidTargetsAndDuplicateDrawSelection() {
        var future = LocalDateTime.now().plusHours(1);
        assertThrows(BizException.class, () -> service.create(request("GROUPS",future,future.plusHours(1),future.plusHours(2),null,List.of())));
        assertThrows(BizException.class, () -> service.manualDraw(1,List.of(1L,1L)));
        verifyNoInteractions(jdbc);
    }
    @Test void disabledTargetIsRejected() {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        when(jdbc.queryForObject(contains("status=1"), eq(Integer.class), eq(9L))).thenReturn  (0);
        var svc = new ActivityService(jdbc, tx);
        var future = LocalDateTime.now().plusHours(1);
        assertThrows(BizException.class, () -> svc.create(request("USERS",future,future.plusHours(1),future.plusHours(2),null,List.of(9L))));
        verify(jdbc).queryForObject(contains("status=1"), eq(Integer.class), eq(9L));
    }
    @Test void archivedActivityIsHiddenAndCannotBeDrawn() throws Exception {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(1L);
        var now = Timestamp.valueOf(LocalDateTime.now());
        when(rs.getTimestamp("start_time")).thenReturn(now);
        when(rs.getTimestamp("end_time")).thenReturn(now);
        when(rs.getTimestamp("draw_time")).thenReturn(now);
        when(rs.getTimestamp("archived_at")).thenReturn(now);
        when(jdbc.query(startsWith("SELECT * FROM activity"), any(RowMapper.class), eq(1L)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(1)).mapRow(rs,0)));
        var svc = new ActivityService(jdbc,tx);
        assertEquals(404, assertThrows(BizException.class, () -> svc.get(1)).getStatus());
        assertNotNull(svc.getAdmin(1).archivedAt());
        assertEquals("activity_archived", assertThrows(BizException.class, () -> svc.manualDraw(1,List.of())).getCode());
        assertEquals("activity_already_archived", assertThrows(BizException.class, () -> svc.setArchived(1,true)).getCode());
        verify(jdbc, atLeastOnce()).query(contains("FOR UPDATE"), any(RowMapper.class), eq(1L));
        verify(jdbc, never()).update(startsWith("UPDATE activity"), eq(1L));
    }
    @Test void restoreLocksRowAndRetainsData() throws Exception {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(1L);
        var now = Timestamp.valueOf(LocalDateTime.now());
        when(rs.getTimestamp("start_time")).thenReturn(now);
        when(rs.getTimestamp("end_time")).thenReturn(now);
        when(rs.getTimestamp("draw_time")).thenReturn(now);
        when(rs.getTimestamp("archived_at")).thenReturn(now, (Timestamp) null);
        when(jdbc.query(startsWith("SELECT * FROM activity"), any(RowMapper.class), eq(1L)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(1)).mapRow(rs,0)));
        var svc = new ActivityService(jdbc,tx);
        assertNull(svc.setArchived(1,false).archivedAt());
        verify(jdbc).query(contains("FOR UPDATE"), any(RowMapper.class), eq(1L));
        verify(jdbc).update("UPDATE activity SET archived_at=NULL WHERE id=?", 1L);
    }
    @Test void scheduledQueryExcludesArchived() {
        when(jdbc.query(contains("SELECT id FROM activity"), any(RowMapper.class))).thenReturn(List.of());
        service.compensate();
        verify(jdbc).query(contains("archived_at IS NULL"), any(RowMapper.class));
    }
    @Test void emptyManualDrawOnlyAllowedWithoutEligibleParticipants() throws Exception {
        TransactionTemplate tx = mock(TransactionTemplate.class);
        when(tx.execute(any())).thenAnswer(inv -> ((TransactionCallback<?>) inv.getArgument(0)).doInTransaction(null));
        ResultSet rs = mock(ResultSet.class);
        when(rs.getLong("id")).thenReturn(1L);
        when(rs.getString("scope")).thenReturn("ALL");
        when(rs.getTimestamp("start_time")).thenReturn(Timestamp.valueOf(LocalDateTime.now().minusHours(3)));
        when(rs.getTimestamp("end_time")).thenReturn(Timestamp.valueOf(LocalDateTime.now().minusHours(2)));
        when(rs.getTimestamp("draw_time")).thenReturn(Timestamp.valueOf(LocalDateTime.now().minusHours(1)));
        when(rs.getTimestamp("snapshot_at")).thenReturn(Timestamp.valueOf(LocalDateTime.now().minusHours(1)));
        when(jdbc.query(startsWith("SELECT * FROM activity"), any(RowMapper.class), eq(1L)))
                .thenAnswer(inv -> List.of(((RowMapper<?>) inv.getArgument(1)).mapRow(rs,0)));
        when(jdbc.query(startsWith("SELECT a.id,a.username FROM activity_participant"), any(RowMapper.class), eq(1L)))
                .thenReturn(List.of(new ActivityService.Person(2L,"enabled")))
                .thenReturn(List.of());
        when(jdbc.queryForObject(contains("COUNT(*) FROM activity_participant"),eq(Integer.class),eq(1L))).thenReturn(0);
        var svc = new ActivityService(jdbc,tx);
        assertThrows(BizException.class, () -> svc.manualDraw(1,List.of()));
        svc.manualDraw(1,List.of());
        verify(jdbc).update("UPDATE activity SET drawn_at=NOW() WHERE id=?",1L);
    }
}
