package com.open.spring.mvc.notifications;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/** How a phone number typed on /login is read into the E.164 form texts are sent to. */
class PhoneNumbersTest {

    @Test
    void usNumbersAreReadHoweverTheyAreWritten() {
        assertEquals(Optional.of("+18585550123"), PhoneNumbers.normalize("858-555-0123"));
        assertEquals(Optional.of("+18585550123"), PhoneNumbers.normalize("(858) 555 0123"));
        assertEquals(Optional.of("+18585550123"), PhoneNumbers.normalize("1.858.555.0123"));
        assertEquals(Optional.of("+18585550123"), PhoneNumbers.normalize(" +1 858 555 0123 "));
    }

    @Test
    void internationalNumbersKeepTheirCountryCode() {
        assertEquals(Optional.of("+447911123456"), PhoneNumbers.normalize("+44 7911 123456"));
    }

    @Test
    void whatIsNotAPhoneNumberIsRefused() {
        assertTrue(PhoneNumbers.normalize(null).isEmpty());
        assertTrue(PhoneNumbers.normalize("").isEmpty());
        assertTrue(PhoneNumbers.normalize("555-0123").isEmpty(), "too short");
        assertTrue(PhoneNumbers.normalize("call me maybe").isEmpty());
        assertTrue(PhoneNumbers.normalize("858555012345").isEmpty(), "12 digits without a +");
        assertTrue(PhoneNumbers.normalize("058-555-0123").isEmpty(), "area codes never start with 0");
        assertTrue(PhoneNumbers.normalize("858-155-0123").isEmpty(), "exchanges never start with 1");
        assertTrue(PhoneNumbers.normalize("+1234567890123456").isEmpty(), "longer than E.164");
    }

    @Test
    void theGatewayGetsTheNationalNumberAndThePageOnlyTheLastFour() {
        assertEquals("8585550123", PhoneNumbers.nationalDigits("+18585550123"));
        assertEquals("•••• 0123", PhoneNumbers.masked("+18585550123"));
        assertEquals("", PhoneNumbers.masked(null));
    }
}
