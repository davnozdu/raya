#include "translator.h"

#include <stdlib.h>
#include <string.h>

#include "llama.h"
#include "ggml-backend.h"

enum { CONTEXT = 1024, BATCH = 512, ROOM = 8192 };

struct translator {
    struct llama_model *model;
    struct llama_context *ctx;
    llama_token begin, user, assistant;
    /* The last question. While a text is being typed the next one begins alike, and that part is not read again. */
    llama_token held[CONTEXT];
    int count;
};

static bool one(const struct llama_vocab *vocab, const char *name, llama_token *token) {
    return llama_tokenize(vocab, name, (int)strlen(name), token, 1, false, true) == 1;
}

translator_t *translator_open(const char *path, const char *device, int threads) {
    llama_backend_init();
    ggml_backend_dev_t devices[2] = {device ? ggml_backend_dev_by_name(device) : NULL, NULL};
    if (device && !devices[0]) return NULL;
    translator_t *t = calloc(1, sizeof *t);
    if (!t) return NULL;
    struct llama_model_params mp = llama_model_default_params();
    /* An empty list of devices: nothing but the processor, whatever else there is. */
    mp.devices = devices;
    mp.n_gpu_layers = device ? 999 : 0;
    t->model = llama_model_load_from_file(path, mp);
    if (t->model) {
        struct llama_context_params cp = llama_context_default_params();
        cp.n_ctx = CONTEXT;
        cp.n_batch = BATCH;
        cp.n_ubatch = BATCH;
        cp.n_threads = threads;
        cp.n_threads_batch = threads;
        if (!device) { cp.offload_kqv = false; cp.op_offload = false; }
        t->ctx = llama_init_from_model(t->model, cp);
        const struct llama_vocab *vocab = llama_model_get_vocab(t->model);
        if (t->ctx && one(vocab, "<｜hy_begin▁of▁sentence｜>", &t->begin) && one(vocab, "<｜hy_User｜>", &t->user) && one(vocab, "<｜hy_Assistant｜>", &t->assistant)) return t;
    }
    translator_close(t);
    return NULL;
}

void translator_close(translator_t *t) {
    if (!t) return;
    if (t->ctx) llama_free(t->ctx);
    if (t->model) llama_model_free(t->model);
    free(t);
}

/* Without the bytes of a character that is not whole yet. */
static int whole(const char *s, int len) {
    int i = len;
    while (i > 0 && len - i < 3 && ((unsigned char)s[i - 1] & 0xC0) == 0x80) i--;
    if (i == 0) return len;
    unsigned char lead = (unsigned char)s[i - 1];
    int need = lead >= 0xF0 ? 4 : lead >= 0xE0 ? 3 : lead >= 0xC0 ? 2 : 1;
    return len - (i - 1) < need ? i - 1 : len;
}

static bool forget(translator_t *t, int from) {
    llama_memory_t memory = llama_get_memory(t->ctx);
    if (llama_memory_seq_rm(memory, 0, from, -1)) { t->count = from; return true; }
    llama_memory_clear(memory, true);
    t->count = 0;
    return from == 0;
}

int translator_run(translator_t *t, const char *ask, int len, char **out, translator_hear hear, void *data) {
    const struct llama_vocab *vocab = llama_model_get_vocab(t->model);
    llama_token tokens[CONTEXT];
    tokens[0] = t->begin;
    tokens[1] = t->user;
    /* What looks like a sign of the model's own in the text is only text. */
    int count = llama_tokenize(vocab, ask, len, tokens + 2, CONTEXT / 2 - 3, false, false);
    if (count <= 0) return -1;
    count += 2;
    tokens[count++] = t->assistant;
    int most = CONTEXT - count;

    int same = 0;
    while (same < count - 1 && same < t->count && t->held[same] == tokens[same]) same++;
    if (!forget(t, same)) same = 0;

    char *text = malloc(ROOM);
    if (!text) return -1;
    int wrote = 0, kinds = llama_vocab_n_tokens(vocab);
    bool done = false;
    struct llama_batch batch = llama_batch_get_one(tokens + same, count - same);
    for (int i = 0; i < most; i++) {
        if (!hear(data, text, whole(text, wrote))) break;
        if (llama_decode(t->ctx, batch) != 0) { forget(t, 0); break; }
        if (i == 0) { memcpy(t->held, tokens, (size_t)count * sizeof *tokens); t->count = count; }
        const float *logits = llama_get_logits_ith(t->ctx, -1);
        if (!logits) break;
        llama_token next = 0;
        for (int k = 1; k < kinds; k++) if (logits[k] > logits[next]) next = k;
        if (llama_vocab_is_eog(vocab, next)) { done = true; break; }
        int n = llama_token_to_piece(vocab, next, text + wrote, ROOM - wrote, 0, false);
        if (n < 0) break;
        wrote += n;
        tokens[0] = next;
        batch = llama_batch_get_one(tokens, 1);
    }
    if (!done) { free(text); return -1; }
    *out = text;
    return wrote;
}
