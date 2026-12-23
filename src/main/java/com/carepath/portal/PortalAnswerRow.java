package com.carepath.portal;

import java.time.Instant;

/** One answer as the portal reads it, with the visit whose review it answers. */
public interface PortalAnswerRow {

    Long getVisitId();

    String getKind();

    String getBody();

    Instant getCreatedAt();
}
