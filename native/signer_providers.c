#include <openssl/provider.h>

// hapsigner encrypts p12 cert bags with pbeWithSHA1And40BitRC2-CBC, which OpenSSL 3 only offers
// through the (statically built-in) legacy provider.
__attribute__((constructor)) static void load_providers(void)
{
    OSSL_PROVIDER_load(NULL, "legacy");
    OSSL_PROVIDER_load(NULL, "default");
}
