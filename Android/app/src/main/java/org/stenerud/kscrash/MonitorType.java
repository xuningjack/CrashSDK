package org.stenerud.kscrash;



/**
 * 监控的异常类别，对应KSCrashMonitorType.h
 * @author Jack
 */
public enum MonitorType {
    // Note: This must be kept in sync with KSCrashMonitorType.h
    None(0),

    /* Captures and reports POSIX signals. */
    Signal(0x02),
    /* Captures and reports C++ exceptions.
     * Note: This will slightly slow down exception processing.
     */
    CPPException(0x04),
    /* Accepts and reports user-generated exceptions. */
    UserReported(0x20),
    /* Keeps track of and injects system information. */
    System(0x40),
    /* Keeps track of and injects application state. */
    ApplicationState(0x80),

    All(Signal.value | CPPException.value | UserReported.value | System.value | ApplicationState.value),
    Experimental(None.value),
    Optional(None.value),
    Required(System.value | ApplicationState.value),

    DebuggerUnsafe(Signal.value | CPPException.value),
    DebuggerSafe(All.value & ~DebuggerUnsafe.value),
    RequiresAsyncSafety(Signal.value),
    RequiresNoAsyncSafety(All.value & ~RequiresAsyncSafety.value),
    ProductionSafe(All.value & ~Experimental.value),
    ProductionSafeMinimal(ProductionSafe.value & ~Optional.value),
    Manual(Required.value | UserReported.value);

    public final int value;

    MonitorType(int value) {
        this.value = value;
    }
}
