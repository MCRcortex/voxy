#ifndef _POS_UTIL_DECL
#define _POS_UTIL_DECL

uint getLoDLevel(uvec2 packedPos) {
    return packedPos.x>>28;
}

ivec3 getLoDPosition(uvec2 packedPos) {
    int y = ((int(packedPos.x)<<4)>>20);
    int x = (int(packedPos.y)<<8)>>8;
    int z = int((packedPos.x&((1u<<16)-1))<<8);
    z |= int(packedPos.y>>24);
    z <<= 8;
    z >>= 8;
    return ivec3(x,y,z);
}

#endif