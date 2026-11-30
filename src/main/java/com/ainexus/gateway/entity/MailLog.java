package com.ainexus.gateway.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/** Outbound mail delivery audit trail: every SMTP attempt is recorded for administrators. */
@Data
@TableName("mail_log")
public class MailLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String recipient;
    private String subject;
    /** TEST or RELEASE_NOTE */
    private String scenario;
    /** SUCCESS or FAILED */
    private String status;
    private String errorMessage;
    private Long releaseNoteId;
    private LocalDateTime createTime;
}
