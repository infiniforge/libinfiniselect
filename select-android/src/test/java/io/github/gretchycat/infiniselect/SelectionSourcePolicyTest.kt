package io.github.gretchycat.infiniselect

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionSourcePolicyTest {
    @Test fun installedFolderOwnsSelectionAndNeverFallsBackAfterAnError() {
        for (required in listOf(false, true)) {
            assertEquals(SelectionSourcePolicy.Route.FOLDER, SelectionSourcePolicy.choose(true, required))
            assertEquals(SelectionSourcePolicy.Route.UNAVAILABLE, SelectionSourcePolicy.choose(true, required, true))
        }
    }
    @Test fun absentCompanionUsesSafOnlyWhenTheFeatureDoesNotRequireFolder() {
        assertEquals(SelectionSourcePolicy.Route.SAF, SelectionSourcePolicy.choose(false))
        assertEquals(SelectionSourcePolicy.Route.UNAVAILABLE, SelectionSourcePolicy.choose(false, true))
    }
}
