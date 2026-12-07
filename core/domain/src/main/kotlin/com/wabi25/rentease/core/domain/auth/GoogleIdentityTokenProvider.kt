package com.wabi25.rentease.core.domain.auth

interface GoogleIdentityTokenProvider {
    suspend fun requestAuthorizedToken(expectedSubject: String): String?
}
