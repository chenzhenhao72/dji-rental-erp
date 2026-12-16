package com.dji.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.event.TransactionPhase;
import javax.annotation.PreDestroy;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Coalesced after-commit refresh: at most one dedicated worker, including lock retries. */
@Component @Slf4j
public class ScheduleOptimizationRefreshListener {
 private final ScheduleOptimizationCoordinator coordinator;
 private final ScheduledExecutorService worker;
 private final AtomicBoolean dirty=new AtomicBoolean();
 private final AtomicBoolean scheduled=new AtomicBoolean();
 private volatile boolean closed;
 public ScheduleOptimizationRefreshListener(ScheduleOptimizationCoordinator coordinator) {
  this.coordinator=coordinator;
  this.worker=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"schedule-optimization-refresh");t.setDaemon(true);return t;});
 }
 @TransactionalEventListener(phase=TransactionPhase.AFTER_COMMIT)
 public void refresh(ScheduleOptimizationChangedEvent event) {dirty.set(true);schedule(0);}
 private void schedule(long delay) {
  if(closed || !scheduled.compareAndSet(false,true))return;
  try {worker.schedule(this::drain,delay,TimeUnit.MILLISECONDS);}
  catch(RejectedExecutionException e){scheduled.set(false);if(!closed)throw e;}
 }
 private void drain() {
  long delay=0;
  try {
   dirty.set(false);
   if("SKIPPED".equals(coordinator.runLocked().get("status"))){dirty.set(true);delay=1000;}
  } catch(RuntimeException e){log.warn("排机调整后重新检测失败，保留下一轮定时重试");}
  finally {
   scheduled.set(false);
   // Covers commits during a scan and the small release/schedule window without lost wakeups.
   if(dirty.get())schedule(delay);
  }
 }
 @PreDestroy public void close(){closed=true;worker.shutdownNow();}
}
