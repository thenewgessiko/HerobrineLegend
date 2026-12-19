package it.gesy.herobrine;

/** The return enum moved from TimeSkipEvent to ClockTimeSkipEvent in modern Paper. */
final class NightSkip {
    static boolean sleep(Object event) {
        try {
            Object value=event.getClass().getMethod("getSkipReason").invoke(event);
            return value instanceof Enum<?> reason && reason.name().equals("NIGHT_SKIP");
        } catch(ReflectiveOperationException | SecurityException | LinkageError unavailable){
            return false; // Never cancel unrelated time commands on unknown APIs.
        }
    }
}
