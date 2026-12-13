package eg.wmsolutions.hospital.clinical;

/** How often a drug is given. Nursing builds the dose schedule from this; PRN doses are recorded when given. */
public enum FrequencyCode {
    ONCE(0), Q4H(4), Q6H(6), Q8H(8), Q12H(12), Q24H(24), PRN(0);

    private final int hours;

    FrequencyCode(int hours) {
        this.hours = hours;
    }

    /** Hours between doses; 0 for ONCE and PRN. */
    public int hours() {
        return hours;
    }
}
