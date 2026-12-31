package com.carepath.share;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** The app doesn't start with a setting it can't read, or with one that asks real patients to agree to a draft. */
@Configuration
public class RecordSharingConfig {

    @Bean
    RecordSharing recordSharing(Environment environment) {
        RecordSharing sharing = RecordSharing.of(environment);
        if (sharing == RecordSharing.ON && ConsentText.isDraft()) {
            throw new IllegalStateException("RECORD_SHARING can't be on while the consent text is a draft ("
                    + ConsentText.VERSION + "); use trial, with made-up data only");
        }
        return sharing;
    }
}
