package com.dji.sync;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;
import java.sql.*;

/** Fail before any scheduling tasks when the opt-in target contract is incomplete. */
@Component
public class SyncTargetSchemaCheck implements InitializingBean {
    private final DataSource dataSource; private final boolean enabled;
    public SyncTargetSchemaCheck(DataSource ds,@Value("${cross-site-sync.target.enabled:false}") boolean enabled) {dataSource=ds;this.enabled=enabled;}
    @Override public void afterPropertiesSet() throws Exception {
        if(!enabled) return;
        try(Connection c=dataSource.getConnection()) {
            for(String table:SyncTargetInterceptor.TABLES) {
                try(PreparedStatement s=c.prepareStatement("SELECT sync_source,sync_source_id,sync_payload_hash,sync_payload_json,sync_source_modified_at,sync_synced_at,sync_target_projection_hash FROM `"+table+"` WHERE 1=0")) {s.executeQuery().close();}
                catch(SQLException e) {throw new IllegalStateException("同步目标元数据不完整: "+table,e);}
            }
        }
    }
}
