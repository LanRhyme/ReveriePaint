// Sample Pixel Macro - ReveriePaint 插件像素脚本示例
// 宿主 API: host.invoke(method, argsObject) 返回 JSON 信封字符串 {ok, value|error}
// 像素为**预乘** RGBA8 (行优先, 原点在画布左上), 二进制通道走 host.base64
// 入口约定: function main(params) — params 为 params.json 声明式表单的用户值
function main(params) {
    if (!host.base64) {
        return { ok: false, error: "host.base64 unavailable" };
    }

    const info = JSON.parse(host.invoke("document.info", {}));
    if (!info.ok) {
        host.log("document.info failed:", info.error);
        return { ok: false, error: info.error };
    }
    const docW = info.value.width;
    const docH = info.value.height;
    const layer = info.value.currentLayer;

    // 以画布中心为原点取正方形区域, 并夹到文档内 (宿主单次区域上限 1024x1024)
    const size = Math.max(1, Math.min(params.size || 64, docW, docH, 1024));
    const x = Math.floor((docW - size) / 2);
    const y = Math.floor((docH - size) / 2);

    const read = JSON.parse(host.invoke("pixels.read", {
        index: layer, x: x, y: y, width: size, height: size,
    }));
    if (!read.ok) {
        host.log("pixels.read failed:", read.error);
        return { ok: false, error: read.error };
    }
    const region = read.value;
    const bytes = host.base64.decode(region.data);
    if (bytes.length !== region.width * region.height * 4) {
        return { ok: false, error: "unexpected pixel buffer length" };
    }

    // 反色必须先还原直通色再重新预乘: 直接 255-byte 会让半透明像素算出 rgb > a 的非法预乘值
    const opaque = params.forceOpaque === true;
    for (let i = 0; i < bytes.length; i += 4) {
        const a = bytes[i + 3];
        if (a === 0) continue; // 全透明像素没有颜色信息
        const outA = opaque ? 255 : a;
        for (let ch = 0; ch < 3; ch++) {
            const straight = Math.round(bytes[i + ch] * 255 / a);
            bytes[i + ch] = Math.round((255 - straight) * outA / 255);
        }
        bytes[i + 3] = outA;
    }

    const written = JSON.parse(host.invoke("pixels.write", {
        index: layer, x: x, y: y, width: region.width, height: region.height,
        data: host.base64.encode(bytes),
    }));
    if (!written.ok) {
        host.log("pixels.write failed:", written.error);
        return { ok: false, error: written.error };
    }

    host.log("inverted", region.width + "x" + region.height, "at", x + "," + y, "layer", layer);
    return { ok: true, layer: layer, x: x, y: y, width: region.width, height: region.height };
}
