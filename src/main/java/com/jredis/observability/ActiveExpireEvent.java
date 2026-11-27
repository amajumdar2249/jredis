package com.jredis.observability;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Custom Java Flight Recorder (JFR) event emitted per active key expiration cycle
 * inside the event loop cron tick.
 */
@Name("com.jredis.ActiveExpire")
@Label("JRedis Active Expire Cycle")
@Description("Probabilistic active key expiration sweep inside the single-threaded event loop")
@Category({"JRedis", "Expiration"})
@StackTrace(false)
public class ActiveExpireEvent extends Event {
    @Label("Expired Keys Count")
    public int expiredCount;

    @Label("Duration (microseconds)")
    public long durationMicros;

    @Label("Hit Time Budget")
    public boolean timedOut;
}
