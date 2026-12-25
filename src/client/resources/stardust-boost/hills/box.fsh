layout(early_fragment_tests) in;
layout(std430, binding = 1) writeonly buffer Visible {
	uint visible[];
};
layout(location = 0) flat in int slot;

void main() {
	visible[slot] = FRAME;
}
