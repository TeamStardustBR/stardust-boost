package br.com.teamstardust.boost.pack;

/** Formatos de {@code colortexNFormat}: os números do OpenGL e o do Vulkan (sem RGB de 3 canais lá: vira RGBA). */
public enum PixelFormat {
	R8(0x8229, 0x1903, 0x1401, 9),
	RG8(0x822B, 0x8227, 0x1401, 16),
	RGB8(0x8051, 0x1908, 0x1401, 37),
	RGBA8(0x8058, 0x1908, 0x1401, 37),
	R16(0x822A, 0x1903, 0x1403, 70),
	RG16(0x822C, 0x8227, 0x1403, 77),
	RGB16(0x8054, 0x1908, 0x1403, 91),
	RGBA16(0x805B, 0x1908, 0x1403, 91),
	R16F(0x822D, 0x1903, 0x1406, 76),
	RG16F(0x822F, 0x8227, 0x1406, 83),
	RGB16F(0x881B, 0x1908, 0x1406, 97),
	RGBA16F(0x881A, 0x1908, 0x1406, 97),
	R32F(0x822E, 0x1903, 0x1406, 100),
	RG32F(0x8230, 0x8227, 0x1406, 103),
	RGB32F(0x8815, 0x1908, 0x1406, 109),
	RGBA32F(0x8814, 0x1908, 0x1406, 109),
	R11F_G11F_B10F(0x8C3A, 0x1907, 0x1406, 122),
	RGB10_A2(0x8059, 0x1908, 0x1401, 64);

	public final int glInternal, glFormat, glType, vulkan;

	PixelFormat(int glInternal, int glFormat, int glType, int vulkan) {
		this.glInternal = glInternal;
		this.glFormat = glFormat;
		this.glType = glType;
		this.vulkan = vulkan;
	}
}
