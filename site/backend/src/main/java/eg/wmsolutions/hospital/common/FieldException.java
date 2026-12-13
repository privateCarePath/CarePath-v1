package eg.wmsolutions.hospital.common;

/** A rule on one field that bean validation cannot express (depends on another field or on stored data). Answers 422. */
public class FieldException extends RuntimeException {
    private final String field;

    public FieldException(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
