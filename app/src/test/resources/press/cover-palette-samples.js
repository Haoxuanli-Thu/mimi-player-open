/* Run in the 2.7.1 WebView with cover-palette.js loaded. */
window.samplePressCoverPalette = async function () {
  const sizes = [[17, 23], [32, 32], [43, 59], [128, 128], [247, 179]];
  const samples = [];
  for (const [width, height] of sizes) {
    const source = document.createElement("canvas");
    source.width = width;
    source.height = height;
    const context = source.getContext("2d", { willReadFrequently: true });
    const imageData = context.createImageData(width, height);
    let seed = width * height + 17;
    for (let i = 0; i < imageData.data.length; i += 4) {
      seed ^= seed << 13;
      seed ^= seed >>> 17;
      seed ^= seed << 5;
      imageData.data[i] = seed >>> 16 & 255;
      imageData.data[i + 1] = seed >>> 8 & 255;
      imageData.data[i + 2] = seed & 255;
      imageData.data[i + 3] = i % 7 === 0 ? seed >>> 24 : 255;
    }
    context.putImageData(imageData, 0, 0);
    const cover = new Image();
    cover.src = source.toDataURL("image/png");
    await cover.decode();

    const sample = new OffscreenCanvas(32, 32);
    const sampler = sample.getContext("2d", { willReadFrequently: true });
    sampler.imageSmoothingEnabled = true;
    sampler.imageSmoothingQuality = "high";
    sampler.drawImage(cover, 0, 0, 32, 32);
    samples.push({
      width, height,
      colors: MimiCoverPalette.extractFromImage(cover),
      rgba: btoa(String.fromCharCode(...sampler.getImageData(0, 0, 32, 32).data)),
    });
  }
  return samples;
};
