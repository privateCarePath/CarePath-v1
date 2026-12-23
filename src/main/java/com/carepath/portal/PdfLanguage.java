package com.carepath.portal;

/** The language of the PDF's own words. What a clinic or the patient wrote stays as written. */
public enum PdfLanguage {
    AR,
    EN;

    public boolean rightToLeft() {
        return this == AR;
    }
}
