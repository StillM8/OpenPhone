#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"
static void words(const char *j, int commits) { /* prints every "text" of commit events, or of a file piece */
  if (!j) return;
  const char *p = j;
  if (commits) { while ((p = strstr(p, "\"type\":\"commit\""))) { const char *end = strstr(p + 5, "\"type\":"); const char *q = p; while ((q = strstr(q, "\"text\":\"")) && (!end || q < end)) { q += 8; while (*q && *q != '"') { if (*q == '\\') q++; putchar(*q++); } putchar(' '); } p += 5; } return; }
  while ((p = strstr(p, "\"text\":\""))) { p += 8; while (*p && *p != '"') { if (*p == '\\') p++; putchar(*p++); } putchar(' '); }
}
int main(int c, char **v) {
  char err[512] = "", line[512]; tinyasr_models *m = tinyasr_load_file(v[1], v[2], err, sizeof err); if (!m) { fprintf(stderr, "%s\n", err); return 1; }
  tinyasr_set_threads(m, 4);
  while (fgets(line, sizeof line, stdin)) {
    line[strcspn(line, "\n")] = 0; FILE *f = fopen(line, "rb"); fseek(f, 0, SEEK_END); size_t n = ftell(f) / 4; rewind(f); float *x = malloc(n * 4 + 4); if (fread(x, 4, n, f) != n) return 2; fclose(f);
    if (!strcmp(v[4], "live")) { tinyasr_session *s = tinyasr_session_new(m, v[3], NULL, 0, 0, err, sizeof err); if (!s) { fprintf(stderr, "%s\n", err); return 3; }
      for (size_t i = 0; i < n; i += 1600) words(tinyasr_session_push(s, x + i, n - i < 1600 ? n - i : 1600), 1); words(tinyasr_session_finish(s), 1); tinyasr_session_free(s);
    } else { tinyasr_file *s = tinyasr_file_new(m, v[3], 0, err, sizeof err); if (!s) { fprintf(stderr, "%s\n", err); return 3; } const char *j; tinyasr_file_push(s, x, n); while ((j = tinyasr_file_next(s))) words(j, 0); tinyasr_file_finish(s); while ((j = tinyasr_file_next(s))) words(j, 0); tinyasr_file_free(s); }
    putchar('\n'); fflush(stdout); free(x);
  }
}
