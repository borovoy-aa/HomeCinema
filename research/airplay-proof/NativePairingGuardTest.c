/* GPL-3.0 test harness for exact patched UxPlay source. Never opens sockets. */
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include "pairing.c"

int main(void) {
    pairing_session_t session = {0};
    unsigned char key[ED25519_KEY_SIZE] = {1};
    unsigned char other[ED25519_KEY_SIZE] = {2};
    unsigned char proof[20] = {0};
    unsigned char authtag[GCM_AUTHTAG_SIZE] = {0};

    assert(!node01_pin_key_matches(NULL, key));
    assert(!node01_pin_key_matches(&session, NULL));
    assert(!node01_pin_key_matches(&session, key));
    assert(!node01_pair_verified(&session));
    pairing_session_set_setup_status(&session);
    assert(!node01_pair_verified(&session)); // generic PAIR-SETUP is not authenticated
    assert(!node01_pin_key_matches(&session, key));
    session.pair_setup = true;
    memcpy(session.client_pk, key, sizeof(key));
    assert(node01_pin_key_matches(&session, key));
    assert(!node01_pin_key_matches(&session, other)); // key substitution denied
    session.status = STATUS_HANDSHAKE;
    assert(!node01_pair_verified(&session));
    session.status = STATUS_FINISHED;
    assert(node01_pair_verified(&session)); // exact post-signature state

    assert(srp_validate_proof(&session, NULL, key, sizeof(key), proof, sizeof(proof), sizeof(proof)) < 0);
    assert(srp_confirm_pair_setup(&session, NULL, key, authtag) < 0); // out of order SRP stage
    srp_t srp = {0};
    session.srp = &srp;
    assert(srp_validate_proof(&session, NULL, key, -1, proof, sizeof(proof), sizeof(proof)) < 0);
    assert(srp_validate_proof(&session, NULL, key, sizeof(key), proof, 21, sizeof(proof)) < 0);
    assert(srp_validate_proof(&session, NULL, key, sizeof(key), proof, sizeof(proof), 64) < 0);
    assert(srp_confirm_pair_setup(&session, NULL, key, authtag) < 0); // proof not validated
    srp.proof_validated = true;
    assert(srp_validate_proof(&session, NULL, key, sizeof(key), proof, sizeof(proof), sizeof(proof)) < 0);
    session.srp = NULL;
    puts("Native pairing guards: generic setup, wrong key, unfinished signature, invalid SRP stage/length, replay denied");
    return 0;
}
