package eg.wmsolutions.hospital.common;

/** Thrown for missing records and for records of another hospital alike, so a 404 never reveals that something exists. */
public class NotFoundException extends RuntimeException {
    public NotFoundException() {
        super("not found");
    }
}
