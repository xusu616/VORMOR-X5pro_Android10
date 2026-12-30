// SPDX-License-Identifier: Apache-2.0
// Android 10 wire layout follows AOSP libprocessgroup/cgrouprc_format.
// Register existing mounts for the legacy init used by this device.
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <mntent.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

struct CgroupFileHeader {
    uint32_t version;
    uint32_t controller_count;
};

struct CgroupController {
    uint32_t version;
    uint32_t flags;
    char name[16];
    char path[32];
};

_Static_assert(sizeof(struct CgroupFileHeader) == 8, "AOSP cgroup header ABI");
_Static_assert(sizeof(struct CgroupController) == 56, "AOSP controller ABI");

static const char *registry = "/dev/cgroup_info/cgroup.rc";

static void fail(const char *operation) {
    perror(operation);
    exit(EXIT_FAILURE);
}

static void write_all(int fd, const void *data, size_t length) {
    const unsigned char *next = data;
    while (length > 0) {
        ssize_t written = write(fd, next, length);
        if (written < 0 && errno == EINTR) continue;
        if (written <= 0) {
            if (written == 0) errno = EIO;
            fail("write cgroup registry");
        }
        next += written;
        length -= (size_t)written;
    }
}

int main(int argc, char **argv) {
    if (argc != 2) {
        fprintf(stderr, "Usage: %s <Android 10 cgroup descriptor template>\n", argv[0]);
        return EXIT_FAILURE;
    }
    int input = open(argv[1], O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (input < 0) fail("open descriptor template");
    struct stat info;
    if (fstat(input, &info) != 0) fail("stat descriptor template");
    if (!S_ISREG(info.st_mode) || info.st_size < (off_t)sizeof(struct CgroupFileHeader)) {
        fprintf(stderr, "Invalid descriptor template size or type\n");
        return EXIT_FAILURE;
    }
    size_t length = (size_t)info.st_size;
    void *data = mmap(NULL, length, PROT_READ | PROT_WRITE, MAP_PRIVATE, input, 0);
    if (data == MAP_FAILED) fail("map descriptor template");
    close(input);
    struct CgroupFileHeader *header = data;
    size_t payload = length - sizeof(*header);
    if (header->version != 1 || payload % sizeof(struct CgroupController) != 0 ||
        payload / sizeof(struct CgroupController) != header->controller_count) {
        fprintf(stderr, "Descriptor template does not match Android 10 cgroup ABI\n");
        return EXIT_FAILURE;
    }
    struct CgroupController *controllers = (void *)(header + 1);
    FILE *mounts = setmntent("/proc/mounts", "r");
    if (mounts == NULL) fail("open mounts");
    for (uint32_t index = 0; index < header->controller_count; ++index) {
        struct CgroupController *controller = &controllers[index];
        if (memchr(controller->name, '\0', sizeof(controller->name)) == NULL ||
            memchr(controller->path, '\0', sizeof(controller->path)) == NULL ||
            controller->name[0] == '\0' || controller->path[0] != '/' ||
            (controller->version != 1 && controller->version != 2)) {
            fprintf(stderr, "Invalid controller descriptor\n");
            return EXIT_FAILURE;
        }
        controller->flags = 0;
        rewind(mounts);
        struct mntent *mount;
        while ((mount = getmntent(mounts)) != NULL) {
            if (strcmp(mount->mnt_dir, controller->path) != 0) continue;
            bool mounted = controller->version == 2
                ? strcmp(mount->mnt_type, "cgroup2") == 0
                : (strcmp(mount->mnt_type, "cgroup") == 0 &&
                   hasmntopt(mount, controller->name) != NULL) ||
                  (strcmp(controller->name, "cpuset") == 0 &&
                   strcmp(mount->mnt_type, "cpuset") == 0);
            if (mounted) controller->flags = 1;
        }
        printf("cgroup %s path=%s mounted=%u\n", controller->name,
               controller->path, controller->flags);
    }
    endmntent(mounts);

    // A second initializer must not replace a registry already mapped by clients.
    int existing = open(registry, O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
    if (existing >= 0) {
        struct stat current;
        if (fstat(existing, &current) != 0) fail("stat existing registry");
        if (current.st_size != (off_t)length) {
            fprintf(stderr, "Existing cgroup registry has a different size\n");
            return EXIT_FAILURE;
        }
        void *previous = mmap(NULL, length, PROT_READ, MAP_PRIVATE, existing, 0);
        if (previous == MAP_FAILED) fail("map existing registry");
        if (memcmp(previous, data, length) != 0) {
            fprintf(stderr, "Existing cgroup registry has a different owner or configuration\n");
            return EXIT_FAILURE;
        }
        puts("cgroup registry already matches existing mounts");
        return EXIT_SUCCESS;
    }
    if (errno != ENOENT) fail("open existing registry");
    if (mkdir("/dev/cgroup_info", 0711) != 0 && errno != EEXIST) fail("mkdir cgroup_info");
    struct stat directory;
    if (lstat("/dev/cgroup_info", &directory) != 0 || !S_ISDIR(directory.st_mode)) {
        fprintf(stderr, "cgroup_info must be a real directory\n");
        return EXIT_FAILURE;
    }
    if (chown("/dev/cgroup_info", 1000, 1000) != 0) fail("own cgroup_info");
    if (chmod("/dev/cgroup_info", 0711) != 0) fail("protect cgroup_info");
    char temporary[128];
    snprintf(temporary, sizeof(temporary), "/dev/cgroup_info/.cgroup.rc.%ld", (long)getpid());
    int output = open(temporary, O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644);
    if (output < 0) fail("create registry");
    write_all(output, data, length);
    if (fchmod(output, 0644) != 0) fail("set registry permissions");
    if (close(output) != 0) fail("close registry");
    // link() publishes a complete file and refuses to overwrite another initializer.
    if (link(temporary, registry) != 0) {
        int error = errno;
        unlink(temporary);
        errno = error;
        fail("publish registry");
    }
    if (unlink(temporary) != 0) fail("remove registry staging link");
    puts("Android 10 cgroup registry initialized from actual mounts");
    return EXIT_SUCCESS;
}
