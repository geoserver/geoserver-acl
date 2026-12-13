/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class TokensTest {

    @Test
    void splitsOnSpaces() {
        assertThat(Tokens.split("cog  roads\ttopp")).containsExactly("cog", "roads", "topp");
        assertThat(Tokens.split(null)).isEmpty();
        assertThat(Tokens.split("   ")).isEmpty();
    }

    @Test
    void splitsOnUnicodeSpaces() {
        assertThat(Tokens.split("a \u2003 b")).containsExactly("a", "b");
        assertThat(Tokens.split("a \u3000 b")).containsExactly("a", "b");
    }

    @Test
    void refusesUnicodeSpace() {
        List<String> tokens = List.of("a\u2003b");
        assertThatIllegalArgumentException().isThrownBy(() -> Tokens.requireValid(tokens));
    }

    @Test
    void anyTokenInAnyValue() {
        List<String> values = Arrays.asList("topp", null, "GetFeatureInfo");
        assertThat(Tokens.anyContained(List.of("feature"), values)).isTrue();
        assertThat(Tokens.anyContained(List.of("nomatch", "TOPP"), values)).isTrue();
        assertThat(Tokens.anyContained(List.of("nomatch"), values)).isFalse();
        assertThat(Tokens.anyContained(List.of("*"), Arrays.asList(null, null))).isFalse();
    }

    @Test
    void noTokenKeepsAll() {
        assertThat(Tokens.anyContained(List.of(), Arrays.asList(null, null))).isTrue();
    }
}
