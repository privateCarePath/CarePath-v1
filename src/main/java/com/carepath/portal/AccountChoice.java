package com.carepath.portal;

/** What the patient answered when the desk showed them the masked email of their account. */
public enum AccountChoice {
    /** It is theirs: link this clinic to it. */
    LINK_EXISTING,
    /** It isn't, or they cannot sign in to it: give a new setup link. */
    NEW_SETUP_LINK
}
