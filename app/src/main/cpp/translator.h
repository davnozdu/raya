/* The translator: Hy-MT3 through llama.cpp. Used from one thread. */
#pragma once
#include <stdbool.h>

typedef struct translator translator_t;

/* Called with everything written so far, whole characters only; false ends the work. */
typedef bool (*translator_hear)(void *data, const char *text, int len);

/* [device]: the name of a backend's device, as "HTP0"; null: the processor. Null when the model did not open there. */
translator_t *translator_open(const char *path, const char *device, int threads);

/* The likeliest answer to [ask], which is the whole message to the model. Its length is returned and [out] is to be freed; below zero: it failed
 * or was told to end. */
int translator_run(translator_t *t, const char *ask, int len, char **out, translator_hear hear, void *data);

void translator_close(translator_t *t);
