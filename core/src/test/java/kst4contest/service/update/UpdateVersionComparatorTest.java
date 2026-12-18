package kst4contest.service.update;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UpdateVersionComparatorTest {

    @ParameterizedTest
    @CsvSource({
            "1.50.0,1.50.0,false",
            "1.50.1,1.50.0,true",
            "1.49.9,1.50.0,false",
            "1.50.10,1.50.9,true",
            "1.50.0,1.50.0-rc03,true",
            "1.50.0,1.50.0-beta-001,true",
            "1.50.0,1.50.0-alpha.1,true",
            "1.50.0,1.50.0-RC1,true",
            "1.50.0,1.50.0-nightly.20261218.abc1234,false",
            "1.50.0,1.50.0-git.abc1234,false",
            "1.50.0,1.50.0-dev,false",
            "1.50.1,1.50.0-nightly.20261218.abc1234,true",
            "x,1.50.0,false",
            "1.50.0,garbage,false"
    })
    void isNewerFollowsChannelRule(String remote, String installed, boolean expected) {
        assertEquals(expected, UpdateVersionComparator.isNewer(remote, installed));
    }

    @Test
    void nullInputIsNotNewer() {
        assertEquals(false, UpdateVersionComparator.isNewer(null, "1.50.0"));
        assertEquals(false, UpdateVersionComparator.isNewer("1.50.0", null));
    }
}
