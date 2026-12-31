package com.bulut.cloudbot.update

import com.bulut.cloudbot.diagnostics.ErrorCode

/** Only predefined classifications are logged. Never store a URL, token, header or response body. */
object UpdateHttpFailure {
    fun classify(status: Int, rateLimited: Boolean, api: Boolean, hasToken: Boolean): ErrorCode = when {
        !api -> ErrorCode.UPDATE_ASSET_ACCESS
        status == 429 || rateLimited -> ErrorCode.UPDATE_RATE_LIMIT
        status in setOf(401,403,404) && !hasToken -> ErrorCode.UPDATE_AUTH_MISSING
        status == 401 -> ErrorCode.UPDATE_AUTH_REJECTED
        status == 403 -> ErrorCode.UPDATE_AUTH_FORBIDDEN
        status == 404 -> ErrorCode.UPDATE_REPO_NOT_FOUND
        else -> ErrorCode.UPDATE_HTTP_FAILED
    }
}

class UpdateRequestException(val code: ErrorCode) : Exception(code.name)
