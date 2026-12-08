package app.artifold.core

interface TokenStore {
    var token: String?
}

class MemoryTokenStore(@Volatile override var token: String? = null) : TokenStore
