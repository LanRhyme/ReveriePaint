/* Sample Invert - ReveriePaint WASM 像素算法示例 (CC0 示例代码)
 * 协议: 导出 memory + process(w, h, paramsOffset, paramsLen) -> 0
 * 宿主把直通 RGBA 像素放在 memory 偏移 0; 原地反色 RGB, 保留 alpha */
typedef unsigned char u8;

int process(int w, int h, int paramsOffset, int paramsLen) {
    (void)paramsOffset;
    (void)paramsLen;
    u8 *px = (u8 *)0;
    unsigned n = (unsigned)w * (unsigned)h;
    for (unsigned i = 0; i < n; i++) {
        px[i * 4 + 0] = (u8)(255 - px[i * 4 + 0]);
        px[i * 4 + 1] = (u8)(255 - px[i * 4 + 1]);
        px[i * 4 + 2] = (u8)(255 - px[i * 4 + 2]);
    }
    return 0;
}