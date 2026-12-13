package com.carepath.service;

/** A capped list outgrew {@link ListCap#MAX}. Mapped to 500 LIST_TOO_LARGE; the message is logged, never returned. */
public class ListCapExceededException extends RuntimeException {

    private final String listName;

    public ListCapExceededException(String listName, int cap) {
        super("The '" + listName + "' list holds more than " + cap + " rows and must be paged");
        this.listName = listName;
    }

    public String listName() {
        return listName;
    }
}
