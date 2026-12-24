package com.carepath.portal;

import java.time.Instant;

/** One line of the patient's access log as it is read. Never leaves the portal package as it is. */
public interface PortalAccessRow {

    Long getId();

    Instant getAt();

    String getClinic();

    /** The staff member's jobs then, separated by commas; null when none was recorded. */
    String getStaffTypes();

    String getAction();
}
