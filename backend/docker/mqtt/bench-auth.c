#define _POSIX_C_SOURCE 200809L

#include <errno.h>
#include <fcntl.h>
#include <inttypes.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include <mosquitto.h>
#include <mosquitto_broker.h>
#include <mosquitto_plugin.h>
#include <openssl/crypto.h>
#include <openssl/sha.h>

#define ID_LENGTH 32
#define PASSWORD_LENGTH 64
#define CLIENT_ID_LENGTH (2 * ID_LENGTH + 1)
#define MAX_CLIENTS 32
#define MAX_GRANT_BYTES 224
#define MAX_PAYLOAD_BYTES 2048
#define MAX_LEASE_SECONDS 120
#define MIN_PUBLISH_NS INT64_C(200000000)
#define SWEEP_NS INT64_C(200000000)
#define SECOND_NS INT64_C(1000000000)

struct member {
    char origin[ID_LENGTH + 1];
    char password_hash[2 * SHA256_DIGEST_LENGTH + 1];
};

struct grant {
    int64_t expires;
    struct member member[2];
};

struct connection {
    const struct mosquitto *client;
    char id[CLIENT_ID_LENGTH + 1];
    char scope[ID_LENGTH + 1];
    struct grant grant;
    int member_index;
    int64_t deadline_ns;
    int64_t last_publish_ns;
};

struct state {
    mosquitto_plugin_id_t *identifier;
    int grant_directory;
    int64_t last_sweep_ns;
    struct connection connections[MAX_CLIENTS];
};

static bool lower_hex(const char *word, size_t length)
{
    if (word == NULL || strlen(word) != length) return false;
    for (size_t index = 0; index < length; index++) {
        char c = word[index];
        if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) return false;
    }
    return true;
}

static int64_t time_ns(clockid_t clock)
{
    struct timespec now;
    if (clock_gettime(clock, &now) != 0 || now.tv_sec < 0 ||
            now.tv_sec >= INT64_MAX / SECOND_NS) return -1;
    return now.tv_sec * SECOND_NS + now.tv_nsec;
}

static bool read_grant(int directory, const char *scope, struct grant *grant)
{
    char name[ID_LENGTH + sizeof(".lease")];
    snprintf(name, sizeof(name), "%s.lease", scope);
    int file = openat(directory, name, O_RDONLY | O_NOFOLLOW | O_NONBLOCK | O_CLOEXEC);
    if (file < 0) return false;

    struct stat metadata;
    bool size_valid = fstat(file, &metadata) == 0 && S_ISREG(metadata.st_mode) &&
            metadata.st_size > 0 && metadata.st_size <= MAX_GRANT_BYTES;
    char data[MAX_GRANT_BYTES + 1];
    size_t offset = 0;
    if (size_valid) {
        while (offset <= MAX_GRANT_BYTES) {
            ssize_t count = read(file, data + offset, sizeof(data) - offset);
            if (count == 0) break;
            if (count < 0) {
                size_valid = false;
                break;
            }
            offset += (size_t)count;
        }
    }
    close(file);
    if (!size_valid || offset != (size_t)metadata.st_size ||
            memchr(data, '\0', offset) != NULL) return false;

    data[offset] = '\0';
    char *newline = strchr(data, '\n');
    if (newline != NULL && newline[1] != '\0') return false;
    char *cursor = NULL;
    const char *separators = " \t\r\n";
    const char *expiry = strtok_r(data, separators, &cursor);
    if (expiry == NULL || expiry[strspn(expiry, "0123456789")] != '\0') return false;
    errno = 0;
    intmax_t seconds = strtoimax(expiry, NULL, 10);
    if (errno != 0 || seconds <= 0 || seconds >= INT64_MAX / SECOND_NS) return false;
    grant->expires = (int64_t)seconds;
    for (int index = 0; index < 2; index++) {
        const char *origin = strtok_r(NULL, separators, &cursor);
        const char *hash = strtok_r(NULL, separators, &cursor);
        if (!lower_hex(origin, ID_LENGTH) ||
                !lower_hex(hash, 2 * SHA256_DIGEST_LENGTH)) return false;
        memcpy(grant->member[index].origin, origin, ID_LENGTH + 1);
        memcpy(grant->member[index].password_hash, hash, 2 * SHA256_DIGEST_LENGTH + 1);
    }
    return strtok_r(NULL, separators, &cursor) == NULL &&
            strcmp(grant->member[0].origin, grant->member[1].origin) != 0;
}

static bool password_matches(const char *password, const char *expected)
{
    if (!lower_hex(password, PASSWORD_LENGTH)) return false;
    unsigned char digest[SHA256_DIGEST_LENGTH];
    if (SHA256((const unsigned char *)password, PASSWORD_LENGTH, digest) == NULL) return false;
    static const char hex[] = "0123456789abcdef";
    char encoded[2 * SHA256_DIGEST_LENGTH];
    for (size_t index = 0; index < sizeof(digest); index++) {
        encoded[2 * index] = hex[digest[index] >> 4];
        encoded[2 * index + 1] = hex[digest[index] & 15];
    }
    return CRYPTO_memcmp(encoded, expected, sizeof(encoded)) == 0;
}

static struct connection *by_client(struct state *state, const struct mosquitto *client)
{
    if (client == NULL) return NULL;
    for (size_t index = 0; index < MAX_CLIENTS; index++) {
        if (state->connections[index].client == client) return &state->connections[index];
    }
    return NULL;
}

static bool grant_still_authorizes(const struct state *state, const struct connection *connection,
        int64_t monotonic, int64_t realtime)
{
    if (monotonic < 0 || realtime < 0 || monotonic >= connection->deadline_ns ||
            realtime >= connection->grant.expires * SECOND_NS) return false;
    struct grant current;
    if (!read_grant(state->grant_directory, connection->scope, &current) ||
            current.expires != connection->grant.expires) return false;
    for (int index = 0; index < 2; index++) {
        const struct member *previous = &connection->grant.member[index];
        const struct member *member = &current.member[index];
        if (strcmp(previous->origin, member->origin) != 0 ||
                CRYPTO_memcmp(previous->password_hash, member->password_hash,
                    2 * SHA256_DIGEST_LENGTH) != 0) return false;
    }
    return true;
}

static int authenticate(int event, void *event_data, void *userdata)
{
    (void)event;
    struct state *state = userdata;
    const struct mosquitto_evt_basic_auth *request = event_data;
    const char *id = mosquitto_client_id(request->client);
    const char *username = request->username;
    if (id == NULL || username == NULL || strlen(username) != CLIENT_ID_LENGTH ||
            strcmp(id, username) != 0 || username[ID_LENGTH] != '.' ||
            mosquitto_client_protocol_version(request->client) != 5 ||
            !mosquitto_client_clean_session(request->client)) return MOSQ_ERR_AUTH;

    struct connection connection = {.client = request->client, .last_publish_ns = -1};
    memcpy(connection.id, username, sizeof(connection.id));
    memcpy(connection.scope, username, ID_LENGTH);
    const char *origin = username + ID_LENGTH + 1;
    if (!lower_hex(connection.scope, ID_LENGTH) || !lower_hex(origin, ID_LENGTH) ||
            !read_grant(state->grant_directory, connection.scope, &connection.grant)) {
        return MOSQ_ERR_AUTH;
    }

    connection.member_index = strcmp(origin, connection.grant.member[0].origin) == 0 ? 0 : 1;
    const struct member *member = &connection.grant.member[connection.member_index];
    if (strcmp(origin, member->origin) != 0 ||
            !password_matches(request->password, member->password_hash)) return MOSQ_ERR_AUTH;

    int64_t realtime = time_ns(CLOCK_REALTIME);
    int64_t monotonic = time_ns(CLOCK_MONOTONIC);
    if (realtime < 0 || monotonic < 0) return MOSQ_ERR_AUTH;
    int64_t remaining = connection.grant.expires * SECOND_NS - realtime;
    if (remaining <= 0 || remaining > MAX_LEASE_SECONDS * SECOND_NS ||
            monotonic > INT64_MAX - remaining) return MOSQ_ERR_AUTH;
    connection.deadline_ns = monotonic + remaining;

    struct connection *slot = NULL;
    for (size_t index = 0; index < MAX_CLIENTS; index++) {
        struct connection *candidate = &state->connections[index];
        if (strcmp(candidate->id, id) == 0) {
            if (candidate->client != NULL) return MOSQ_ERR_AUTH;
            connection.last_publish_ns = candidate->last_publish_ns;
            // Reconnecting cannot extend a lease after a wall-clock correction.
            if (connection.deadline_ns > candidate->deadline_ns) {
                connection.deadline_ns = candidate->deadline_ns;
            }
            if (monotonic >= connection.deadline_ns) return MOSQ_ERR_AUTH;
            slot = candidate;
            break;
        }
        if (slot == NULL && candidate->client == NULL && candidate->deadline_ns <= monotonic) {
            slot = candidate;
        }
    }
    if (slot == NULL) return MOSQ_ERR_AUTH;
    *slot = connection;
    return MOSQ_ERR_SUCCESS;
}

static bool exact_topic(const char *topic, const char *scope, const char *origin)
{
    char expected[sizeof("bc/v1//") + 2 * ID_LENGTH];
    snprintf(expected, sizeof(expected), "bc/v1/%s/%s", scope, origin);
    return strcmp(topic, expected) == 0;
}

static int check_topic(int event, void *event_data, void *userdata)
{
    (void)event;
    struct state *state = userdata;
    const struct mosquitto_evt_acl_check *request = event_data;
    struct connection *connection = by_client(state, request->client);
    if (connection == NULL || request->topic == NULL || request->retain || request->qos != 0 ||
            request->payloadlen > MAX_PAYLOAD_BYTES) return MOSQ_ERR_ACL_DENIED;

    int64_t now = time_ns(CLOCK_MONOTONIC);
    if (!grant_still_authorizes(state, connection, now, time_ns(CLOCK_REALTIME))) {
        return MOSQ_ERR_ACL_DENIED;
    }

    const struct member *own = &connection->grant.member[connection->member_index];
    const struct member *peer = &connection->grant.member[1 - connection->member_index];
    if (request->access == MOSQ_ACL_WRITE) {
        if (!exact_topic(request->topic, connection->scope, own->origin) ||
                request->payloadlen == 0) return MOSQ_ERR_ACL_DENIED;
        if (connection->last_publish_ns >= 0 &&
                now - connection->last_publish_ns < MIN_PUBLISH_NS) return MOSQ_ERR_ACL_DENIED;
        connection->last_publish_ns = now;
        return MOSQ_ERR_SUCCESS;
    }
    if (request->access == MOSQ_ACL_READ || request->access == MOSQ_ACL_SUBSCRIBE ||
            request->access == MOSQ_ACL_UNSUBSCRIBE) {
        return exact_topic(request->topic, connection->scope, peer->origin)
                ? MOSQ_ERR_SUCCESS : MOSQ_ERR_ACL_DENIED;
    }
    return MOSQ_ERR_ACL_DENIED;
}

static int check_message(int event, void *event_data, void *userdata)
{
    (void)event;
    (void)userdata;
    const struct mosquitto_evt_message *message = event_data;
    // Mosquitto consumes hop-local expiry before this callback. No forwarded metadata is needed.
    return message->properties == NULL ? MOSQ_ERR_SUCCESS : MOSQ_ERR_ACL_DENIED;
}

static int disconnect_client(int event, void *event_data, void *userdata)
{
    (void)event;
    const struct mosquitto_evt_disconnect *disconnect = event_data;
    struct connection *connection = by_client(userdata, disconnect->client);
    if (connection != NULL) connection->client = NULL;
    return MOSQ_ERR_SUCCESS;
}

static int sweep(int event, void *event_data, void *userdata)
{
    (void)event;
    (void)event_data;
    struct state *state = userdata;
    int64_t monotonic = time_ns(CLOCK_MONOTONIC);
    if (monotonic >= 0 && monotonic - state->last_sweep_ns < SWEEP_NS) return MOSQ_ERR_SUCCESS;
    state->last_sweep_ns = monotonic;
    int64_t realtime = time_ns(CLOCK_REALTIME);
    for (size_t index = 0; index < MAX_CLIENTS; index++) {
        struct connection *connection = &state->connections[index];
        if (connection->client != NULL &&
                !grant_still_authorizes(state, connection, monotonic, realtime)) {
            mosquitto_kick_client_by_clientid(connection->id, false);
        }
    }
    return MOSQ_ERR_SUCCESS;
}

static const struct {
    int event;
    MOSQ_FUNC_generic_callback callback;
} callbacks[] = {
    {MOSQ_EVT_BASIC_AUTH, authenticate},
    {MOSQ_EVT_ACL_CHECK, check_topic},
    {MOSQ_EVT_MESSAGE, check_message},
    {MOSQ_EVT_DISCONNECT, disconnect_client},
    {MOSQ_EVT_TICK, sweep},
};

int mosquitto_plugin_version(int count, const int *versions)
{
    for (int index = 0; index < count; index++) {
        if (versions[index] == 5) return 5;
    }
    return -1;
}

int mosquitto_plugin_init(mosquitto_plugin_id_t *identifier, void **userdata,
        struct mosquitto_opt *options, int count)
{
    if (count != 1 || strcmp(options[0].key, "lease_dir") != 0) return MOSQ_ERR_INVAL;
    int directory = open(options[0].value, O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
    if (directory < 0) {
        mosquitto_log_printf(MOSQ_LOG_ERR, "BlindCurve MQTT lease directory is unavailable");
        return MOSQ_ERR_INVAL;
    }
    struct state *state = mosquitto_calloc(1, sizeof(*state));
    if (state == NULL) {
        close(directory);
        return MOSQ_ERR_NOMEM;
    }
    state->identifier = identifier;
    state->grant_directory = directory;
    for (size_t index = 0; index < sizeof(callbacks) / sizeof(callbacks[0]); index++) {
        int result = mosquitto_callback_register(identifier, callbacks[index].event,
                callbacks[index].callback, NULL, state);
        if (result != MOSQ_ERR_SUCCESS) {
            for (size_t registered = 0; registered < index; registered++) {
                mosquitto_callback_unregister(identifier, callbacks[registered].event,
                        callbacks[registered].callback, NULL);
            }
            close(directory);
            mosquitto_free(state);
            return result;
        }
    }
    *userdata = state;
    return MOSQ_ERR_SUCCESS;
}

int mosquitto_plugin_cleanup(void *userdata, struct mosquitto_opt *options, int count)
{
    (void)options;
    (void)count;
    struct state *state = userdata;
    for (size_t index = 0; index < sizeof(callbacks) / sizeof(callbacks[0]); index++) {
        mosquitto_callback_unregister(state->identifier, callbacks[index].event,
                callbacks[index].callback, NULL);
    }
    close(state->grant_directory);
    mosquitto_free(state);
    return MOSQ_ERR_SUCCESS;
}
