package com.carepath.share;

/** A clinic that was agreed to. */
public interface SharedClinicRow {

    Long getShareId();

    String getName();

    /** The link that was agreed to is still active. */
    boolean isLinked();
}
