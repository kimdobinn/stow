package dev.stow.android.update

import android.content.pm.PackageInstaller
import dev.stow.android.i18n.AppLanguage
import dev.stow.android.i18n.Strings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What's said when Android doesn't install an update, and where the way past it is shown. */
class UpdateHelpTest {
    @After fun backToEnglish() = Strings.use(AppLanguage.ENGLISH)

    @Test fun galaxysWithAutoBlockerGetItsSteps() {
        assertEquals(UpdateHelp.GALAXY, UpdateHelp.of("samsung", 34))
        assertEquals(UpdateHelp.GALAXY, UpdateHelp.of("Samsung", 36))
        // One UI 5 has no Auto Blocker.
        assertEquals(UpdateHelp.OTHER, UpdateHelp.of("samsung", 33))
        assertEquals(UpdateHelp.OTHER, UpdateHelp.of("Google", 36))
    }

    @Test fun anAbortedInstallIsSaidWithTheWayPastIt() {
        val failure = InstallFailure.of(PackageInstaller.STATUS_FAILURE_ABORTED, "INSTALL_FAILED_ABORTED: User rejected permissions")
        assertEquals("The update was cancelled or blocked, so it isn't installed.", failure.message)
        assertTrue(failure.refused)
        assertTrue(InstallFailure.of(PackageInstaller.STATUS_FAILURE_BLOCKED, null).refused)
        assertTrue(InstallFailure.of(PackageInstaller.STATUS_FAILURE, "INSTALL_FAILED_VERIFICATION_FAILURE").refused)
    }

    @Test fun whatASettingCantFixComesWithoutSteps() {
        assertFalse(InstallFailure.of(PackageInstaller.STATUS_FAILURE_STORAGE, null).refused)
        assertFalse(InstallFailure.of(PackageInstaller.STATUS_FAILURE, "INSTALL_FAILED_VERSION_DOWNGRADE").refused)
        val signature = InstallFailure.of(PackageInstaller.STATUS_FAILURE_CONFLICT, "INSTALL_FAILED_UPDATE_INCOMPATIBLE")
        assertEquals(InstallFailure.SIGNATURE_MISMATCH, signature.message)
        assertFalse(signature.refused)
    }

    @Test fun galaxysGetThePhonesOwnInstallScreen() {
        assertTrue(SystemInstall.isNeeded("samsung"))
        assertFalse(SystemInstall.isNeeded("Google"))
        assertTrue(SystemInstall.selfUpdateRefused("INSTALL_FAILED_ABORTED: Self update is blocked by unknown source package"))
        // Your own Cancel doesn't bring up another install screen.
        assertFalse(SystemInstall.selfUpdateRefused("INSTALL_FAILED_ABORTED: User rejected permissions"))
        assertFalse(SystemInstall.selfUpdateRefused(null))
    }

    @Test fun theStepsAreInKorean() {
        Strings.use(AppLanguage.KOREAN)
        assertTrue(UpdateHelp.GALAXY.steps.first().contains("보안 위험 자동 차단"))
    }
}
