package com.laosun.core;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Form variants keep their template names; the Path is the suffix that tells them apart. */
public class PartyPickerPathTest {

    @Test
    public void formVariantsSharingANameHaveDistinctPaths() {
        Map<Integer, PartyPicker.Choice> roster = PartyPicker.roster().stream()
                .collect(Collectors.toMap(PartyPicker.Choice::id, Function.identity()));

        Assertions.assertEquals("March 7th", roster.get(1001).name());
        Assertions.assertEquals("March 7th", roster.get(1224).name());
        Assertions.assertEquals("Preservation", roster.get(1001).path());
        Assertions.assertEquals("Hunt", roster.get(1224).path());

        Assertions.assertEquals("Trailblazer", roster.get(8001).name());
        Assertions.assertEquals("Destruction", roster.get(8001).path());
        Assertions.assertEquals("Harmony", roster.get(8005).path());
        Assertions.assertEquals("Remembrance", roster.get(8007).path());
        Assertions.assertEquals("Elation", roster.get(8009).path());
        Assertions.assertTrue(roster.values().stream().allMatch(choice -> !choice.path().isBlank()),
                "every engine roster row has a Path to distinguish form variants");
    }
}
