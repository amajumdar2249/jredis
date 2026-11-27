package com.jredis.observability;

import jdk.jfr.Category;
import jdk.jfr.Description;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/**
 * Custom Java Flight Recorder (JFR) event emitted per executed Redis command
 * when JFR recording is active.
 */
@Name("com.jredis.CommandLatency")
@Label("JRedis Command Latency")
@Description("Execution latency and outcome of a single Redis command on the event loop")
@Category({"JRedis", "Commands"})
@StackTrace(false)
public class CommandLatencyEvent extends Event {
    @Label("Command Name")
    public String command;

    @Label("Duration (microseconds)")
    public long durationMicros;

    @Label("Succeeded")
    public boolean success;
}
