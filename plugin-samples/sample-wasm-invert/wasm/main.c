/* Sample Invert - ReveriePaint WASM 像素算法示例 (CC0 示例代码)
 * 协议: 导出 memory + process(w, h, paramsOffset, paramsLen) -> 0
 * 宿主把预乘 RGBA 像素放在 memory 偏移 0; 原地反色 RGB (a - px[...]), 保留 alpha
 *
 * 注意: 线性地址 0 在 C 语义里是空指针 (UB), 必须经 volatile 访问,
 * 否则 -O2 会把整段存储优化删除 (函数体只剩 return 0) */
typedef unsigned char u8;

int process(int w, int h, int paramsOffset, int paramsLen) {
    (void)paramsOffset;
    (void)paramsLen;
    volatile u8 *px = (volatile u8 *)0;
    unsigned n = (unsigned)w * (unsigned)h;
    for (unsigned i = 0; i < n; i++) {
        unsigned idx = i * 4;
        u8 r = px[idx + 0];
        u8 g = px[idx + 1];
        u8 b = px[idx + 2];
        u8 a = px[idx + 3];
        px[idx + 0] = (u8)(a > r ? a - r : 0);
        px[idx + 1] = (u8)(a > g ? a - g : 0);
        px[idx + 2] = (u8)(a > b ? a - b : 0);
    }
    return 0;
}
