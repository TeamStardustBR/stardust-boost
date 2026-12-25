layout(std140, binding = UBO_PROJECTION) uniform Projection {
	mat4 ProjMat;
};
layout(std140, binding = UBO_GLOBALS) uniform Globals {
	ivec3 CameraBlockPos;
	vec3 CameraOffset;
};
layout(std140, binding = UBO_SECTION) uniform ChunkSection {
	mat4 ModelViewMat;
};
layout(std430, binding = 0) readonly buffer Boxes {
	Box boxes[];
};
layout(location = 0) flat out int slot;

#ifdef VULKAN
#define VERTEX gl_VertexIndex
#define INSTANCE gl_InstanceIndex
#else
#define VERTEX gl_VertexID
#define INSTANCE gl_InstanceID
#endif

void main() {
	Box box = boxes[INSTANCE];
	slot = box.origin.w;
	// mesma conta do terreno: a câmera fica na origem
	vec3 base = vec3(box.origin.xyz - CameraBlockPos) + CameraOffset;
	float pad = 0.1 + 0.001 * length(base + 8.0); // imprecisão da profundidade cresce com a distância
	vec3 lo = base + box.lo.xyz - pad, hi = base + box.hi.xyz + pad;

	int axis = VERTEX / 12, side = VERTEX / 6 % 2, corner = VERTEX % 6;
	int u = (axis + 1) % 3, v = (axis + 2) % 3;
	// só as faces voltadas para a câmera, com folga porque o balanço desloca o olho
	bool facing = side == 0 ? lo[axis] > -1.0 : hi[axis] < 1.0;
	vec3 p;
	p[axis] = side == 0 ? lo[axis] : hi[axis];
	p[u] = corner == 1 || corner == 2 || corner == 4 ? hi[u] : lo[u];
	p[v] = corner == 2 || corner == 4 || corner == 5 ? hi[v] : lo[v];
	gl_Position = slot >= 0 && facing ? ProjMat * ModelViewMat * vec4(p, 1.0) : vec4(0.0);
#ifdef VULKAN
	gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;
#endif
}
