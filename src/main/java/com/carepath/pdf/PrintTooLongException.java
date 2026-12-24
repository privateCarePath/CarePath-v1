package com.carepath.pdf;

/** The print was stopped at its time limit, and there is no file. */
public class PrintTooLongException extends RuntimeException {

    public PrintTooLongException() {
        super("The PDF took too long to print");
    }
}
