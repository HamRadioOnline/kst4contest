package kst4contest.test;

import kst4contest.logic.BandOpportunityResolver;
import kst4contest.model.Band;
import kst4contest.model.ChatPreferences;
import kst4contest.model.ChatMember;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BandOpportunityResolverTest {

    @Test
    void explicitStationNameFrequencyProvidesBandEvidence() {
        ChatMember station = new ChatMember();
        station.setName("Phil 432.357");

        BandOpportunityResolver.Resolution resolution =
                BandOpportunityResolver.resolve(
                        List.of(station),
                        System.currentTimeMillis()
                );

        assertEquals(
                EnumSet.of(Band.B_432),
                resolution.getOfferedBands()
        );
    }

    @Test
    void relativeStationNameFrequencyDoesNotProvideBandEvidence() {
        ChatMember station = new ChatMember();
        station.setName("Mike .180");

        BandOpportunityResolver.Resolution resolution =
                BandOpportunityResolver.resolve(
                        List.of(station),
                        System.currentTimeMillis()
                );

        assertTrue(
                resolution.getOfferedBands().isEmpty()
        );
    }

    @Test
    void resolvesCommonShorthandBandsFromStationName() {
        EnumSet<Band> bands = BandOpportunityResolver.detectBandsFromStationName(
                "Peter QRV 2-70-23/13/9/6/3"
        );

        assertEquals(
                EnumSet.of(
                        Band.B_144,
                        Band.B_432,
                        Band.B_1296,
                        Band.B_2320,
                        Band.B_3400,
                        Band.B_5760,
                        Band.B_10G
                ),
                bands
        );
    }

    @Test
    void doesNotMistakeOnePointTwoCentimetersForTwoMeters() {
        EnumSet<Band> bands = BandOpportunityResolver.detectBandsFromStationName(
                "David 23/3/1.2"
        );

        assertEquals(EnumSet.of(Band.B_1296, Band.B_10G, Band.B_24G), bands);
        assertFalse(bands.contains(Band.B_144));
    }

    @Test
    void keepsOnlyRecentDynamicBandEvidence() {
        long now = 1_000_000L;
        ChatMember station = new ChatMember();
        station.addKnownFrequency(Band.B_144, 144.210);
        station.addKnownFrequency(Band.B_432, 432.210);
        station.getKnownActiveBands().get(Band.B_144).timestampEpoch = now - 5_000L;
        station.getKnownActiveBands().get(Band.B_432).timestampEpoch =
                now - BandOpportunityResolver.RECENT_DYNAMIC_EVIDENCE_MAX_AGE_MS - 1L;

        BandOpportunityResolver.Resolution resolution =
                BandOpportunityResolver.resolve(List.of(station), now);

        assertEquals(EnumSet.of(Band.B_144), resolution.getOfferedBands());
    }

    @Test
    void notQrvOverridesNameAndFrequencyEvidenceAcrossVariants() {
        long now = 1_000_000L;

        ChatMember categoryTwo = new ChatMember();
        categoryTwo.setName("QRV 2m 70cm");
        categoryTwo.addKnownFrequency(Band.B_432, 432.210);
        categoryTwo.getKnownActiveBands().get(Band.B_432).timestampEpoch = now - 1_000L;

        ChatMember categoryThree = new ChatMember();
        categoryThree.setQrv432(false);

        BandOpportunityResolver.Resolution resolution =
                BandOpportunityResolver.resolve(List.of(categoryTwo, categoryThree), now);

        assertTrue(resolution.getOfferedBands().contains(Band.B_432));
        assertFalse(resolution.getAvailableBands().contains(Band.B_432));
        assertTrue(resolution.getAvailableBands().contains(Band.B_144));
    }

    @Test
    void detectsFourAndSixMetersWithoutStealingCmShorthandBands() {
        EnumSet<Band> bands = BandOpportunityResolver.detectBandsFromStationName(
                "QRV 50 70cm 6M 4M"
        );

        assertEquals(
                EnumSet.of(Band.B_50, Band.B_432, Band.B_70),
                bands
        );
    }

    @Test
    void bareSeventyAndBareSixStillMeanCentimeterBands() {
        EnumSet<Band> bands = BandOpportunityResolver.detectBandsFromStationName(
                "QRV 70 6"
        );

        assertEquals(EnumSet.of(Band.B_432, Band.B_5760), bands);
        assertFalse(bands.contains(Band.B_70));
        assertFalse(bands.contains(Band.B_50));
    }

    @Test
    void opportunityRequiresAvailableEnabledAndUnworkedBand() {
        ChatMember station = new ChatMember();
        station.setName("2m 70cm");
        station.setWorked144(true);

        BandOpportunityResolver.Resolution resolution =
                BandOpportunityResolver.resolve(List.of(station), System.currentTimeMillis());

        assertEquals(
                EnumSet.of(Band.B_432),
                resolution.getUnworkedEnabledBands(EnumSet.of(Band.B_144, Band.B_432))
        );
    }

    @Test
    void the24GhzStationSettingEnablesTheBand(@TempDir Path directory) {
        ChatPreferences preferences = new ChatPreferences(directory.resolve("preferences.xml"));
        assertFalse(BandOpportunityResolver.getEnabledStationBands(preferences).contains(Band.B_24G));

        preferences.setStn_bandActive24G(true);

        assertTrue(
                BandOpportunityResolver.getEnabledStationBands(preferences).contains(Band.B_24G));
    }
}
