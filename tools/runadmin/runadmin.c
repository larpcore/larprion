/*
 * runadmin.exe <command line>
 *
 * Its manifest asks for administrator rights; it starts the rest of its command line, which inherits them.
 * Build (llvm-mingw or mingw-w64), then put runadmin.exe in app/src/main/assets:
 *   ./build.sh
 */
#include <windows.h>

int wmain(void) {
    wchar_t *c = GetCommandLineW();

    /* skip our own name, quoted or not */
    if (*c == L'"') {
        c++;
        while (*c && *c != L'"') c++;
        if (*c) c++;
    } else {
        while (*c && *c != L' ' && *c != L'\t') c++;
    }
    while (*c == L' ' || *c == L'\t') c++;
    if (!*c) return 1;

    STARTUPINFOW si = { sizeof(si) };
    PROCESS_INFORMATION pi;
    if (!CreateProcessW(NULL, c, NULL, NULL, TRUE, 0, NULL, NULL, &si, &pi)) return GetLastError();

    WaitForSingleObject(pi.hProcess, INFINITE);
    DWORD code = 0;
    GetExitCodeProcess(pi.hProcess, &code);
    return code;
}
