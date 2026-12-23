/* Read-only startup diagnostic for the KOGG Android ARM64 development image.
 * Uses only the Android system display listing, public properties and sysconf.
 * Does not alter display settings or inspect account or application data. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/system_properties.h>
#include <unistd.h>

#ifndef __aarch64__
#error Build for Android ARM64
#endif

static int prop_is(const char *name, const char *expected) {
    char buf[PROP_VALUE_MAX] = {0};
    return __system_property_get(name, buf) > 0 && strcmp(buf, expected) == 0;
}

int main(void) {
    const long page = sysconf(_SC_PAGESIZE);
    int chip = prop_is("ro.board.platform", "ums512");
    int abi = prop_is("ro.product.cpu.abi", "arm64-v8a");
    int android16 = prop_is("ro.build.version.sdk", "36");
    int vendor = prop_is("ro.vendor.build.version.sdk", "33");
    printf("KOGG ARM64 profile 0.2, pointers=%zu bits, page=%ld bytes\n", sizeof(void*)*8, page);
    printf("arm64=%d ums512=%d api36=%d vendor33=%d\n", abi, chip, android16, vendor);
    FILE *screens = popen("/system/bin/cmd display get-displays", "r");
    if (!screens) return 2;
    char *line = NULL;
    size_t cap = 0;
    int front = 0, rear = 0;
    while (getline(&line, &cap, screens) > 0) {
        int id, width, height, dpi, rotation;
        const char *size = strstr(line, "real ");
        const char *density = strstr(line, "density ");
        const char *rot = strstr(line, "rotation ");
        if (!size || !density || !rot || sscanf(line, " Display id %d:", &id) != 1 ||
            sscanf(size, "real %d x %d", &width, &height) != 2 ||
            sscanf(density, "density %d", &dpi) != 1 ||
            sscanf(rot, "rotation %d", &rotation) != 1) continue;
        int panel = (width == 296 && height == 240) || (width == 240 && height == 296);
        if (id == 0 && width == 720 && height == 1576 && dpi == 272) front = 1;
        else if (id != 0 && panel && dpi == 213 && strstr(line, "FLAG_PRESENTATION")) rear = 1;
        else continue;
        printf("%s %dx%d dpi=%d rotation=%d\n", id == 0 ? "front" : "presentation",
               width, height, dpi, rotation);
    }
    free(line);
    if (pclose(screens) != 0) return 2;
    int ok = sizeof(void*) == 8 && page == 4096 && chip && abi && vendor && android16 && front && rear;
    puts(ok ? "Profile matched. OS boot not tested." : "Profile mismatch or missing display.");
    return ok ? 0 : 1;
}
