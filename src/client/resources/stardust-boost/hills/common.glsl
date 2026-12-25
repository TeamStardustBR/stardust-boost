#version 430
// Mesma fonte no OpenGL e no Vulkan (o shaderc define VULKAN).
#ifdef VULKAN
layout(push_constant) uniform Params { uvec4 params; };
#define UBO_PROJECTION 4
#define UBO_GLOBALS 5
#define UBO_SECTION 6
#else
layout(location = 0) uniform uvec4 params;
// pontos altos, que o jogo não usa
#define UBO_PROJECTION 33
#define UBO_GLOBALS 34
#define UBO_SECTION 35
#endif
#define FRAME params.x

struct Box {
	ivec4 origin; // w = slot em visible[], ou negativo para sempre visível
	vec4 lo;
	vec4 hi;
};
