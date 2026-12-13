/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ListingTest {

    @Test
    void defaults() {
        Listing listing = Listing.all();
        assertThat(listing.tokens()).isEmpty();
        assertThat(listing.offset()).isZero();
        assertThat(listing.limit()).isNull();
    }

    @Test
    void rejectsNegatives() {
        Listing listing = Listing.all();
        assertThatIllegalArgumentException().isThrownBy(() -> listing.withOffset(-1));
        assertThatIllegalArgumentException().isThrownBy(() -> listing.withLimit(-1));
    }

    @Test
    void copiesTokens() {
        List<String> tokens = new ArrayList<>(List.of("a"));
        Listing listing = Listing.all().withTokens(tokens);
        tokens.add("b");
        assertThat(listing.tokens()).containsExactly("a");
    }

    @Test
    void rejectsInvalidTokens() {
        Listing listing = Listing.all();
        List<String> withNull = Arrays.asList("a", null);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listing.withTokens(List.of("new york")))
                .withMessageContaining("new york");
        assertThatIllegalArgumentException().isThrownBy(() -> listing.withTokens(List.of(" ")));
        assertThatIllegalArgumentException().isThrownBy(() -> listing.withTokens(withNull));
        assertThatIllegalArgumentException().isThrownBy(() -> listing.withTokens(null));
    }

    @Test
    void pagesSkipAndLimit() {
        Listing listing = Listing.all();
        List<Integer> middle = pageOfFour(listing.withOffset(1).withLimit(2));
        List<Integer> withoutLimit = pageOfFour(listing.withOffset(2));
        List<Integer> pastTheEnd = pageOfFour(listing.withOffset(9).withLimit(2));
        List<Integer> limitZero = pageOfFour(listing.withLimit(0));

        assertThat(middle).containsExactly(2, 3);
        assertThat(withoutLimit).containsExactly(3, 4);
        assertThat(pastTheEnd).isEmpty();
        assertThat(limitZero).isEmpty();
    }

    private static List<Integer> pageOfFour(Listing listing) {
        Stream<Integer> matches = Stream.of(1, 2, 3, 4);
        return listing.page(matches).toList();
    }
}
