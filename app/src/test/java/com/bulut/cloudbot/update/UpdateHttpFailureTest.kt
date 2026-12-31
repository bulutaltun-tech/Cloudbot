package com.bulut.cloudbot.update

import com.bulut.cloudbot.diagnostics.ErrorCode
import com.bulut.cloudbot.diagnostics.ErrorEntry
import com.bulut.cloudbot.diagnostics.ErrorTrace
import org.junit.Assert.*
import org.junit.Test

class UpdateHttpFailureTest {
    @Test fun distinguishesMissingRejectedForbiddenAndHiddenRepository() {
        assertEquals(ErrorCode.UPDATE_AUTH_MISSING, UpdateHttpFailure.classify(404,false,true,false))
        assertEquals(ErrorCode.UPDATE_AUTH_REJECTED, UpdateHttpFailure.classify(401,false,true,true))
        assertEquals(ErrorCode.UPDATE_AUTH_FORBIDDEN, UpdateHttpFailure.classify(403,false,true,true))
        assertEquals(ErrorCode.UPDATE_REPO_NOT_FOUND, UpdateHttpFailure.classify(404,false,true,true))
    }
    @Test fun distinguishesRateLimitAssetAndUnexpectedHttp() {
        assertEquals(ErrorCode.UPDATE_RATE_LIMIT, UpdateHttpFailure.classify(403,true,true,true))
        assertEquals(ErrorCode.UPDATE_RATE_LIMIT, UpdateHttpFailure.classify(429,false,true,true))
        assertEquals(ErrorCode.UPDATE_ASSET_ACCESS, UpdateHttpFailure.classify(403,false,false,true))
        assertEquals(ErrorCode.UPDATE_HTTP_FAILED, UpdateHttpFailure.classify(500,false,true,true))
    }
    @Test fun reportRetainsCauseAndBuildWithoutSecrets() {
        val error = UpdateRequestException(ErrorCode.UPDATE_NETWORK_FAILED)
        error.initCause(java.io.IOException("https://example.invalid/?token=secret-example"))
        val report = ErrorEntry(0,error.code,ErrorTrace.from(error),10).report()
        assertTrue(report.contains("CB-UPD-012"))
        assertTrue(report.contains("Build: 10"))
        assertTrue(report.contains("java.io.IOException"))
        assertFalse(report.contains("secret-example"))
        assertFalse(report.contains("example.invalid"))
    }
}
