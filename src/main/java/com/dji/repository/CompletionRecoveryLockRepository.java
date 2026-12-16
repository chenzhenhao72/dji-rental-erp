package com.dji.repository;
import org.apache.ibatis.annotations.*;
import org.springframework.stereotype.Repository;
/**
 * Read-lock-only boundary for review of a reserved resource. These scalar reads
 * permit inspection, never mutation. The existing domain write guard remains active;
 * only a successful UNKNOWN -> PROCESSING claim permits the original owner to write.
 */
@Repository
public interface CompletionRecoveryLockRepository {
    @Select("SELECT id FROM eq_equipment WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    Long lockEquipment(@Param("id") Long id);
    @Select("SELECT id FROM rental_order WHERE id=#{id} AND delete_status=0 FOR UPDATE")
    Long lockOrder(@Param("id") Long id);
}
