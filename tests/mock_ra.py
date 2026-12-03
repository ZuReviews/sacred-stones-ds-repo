"""A stand-in RetroArch: answers GET_STATUS, VERSION and READ_CORE_MEMORY over UDP from a fake GBA memory, and logs toggles.
python3 -I tests/mock_ra.py PORT SECONDS LOGFILE"""
import socket, sys, time
port, secs, log = int(sys.argv[1]), float(sys.argv[2]), sys.argv[3]
ew = bytearray(0x40000); iw = bytearray(0x8000)
ew[0x2BCF0 + 0x0E] = 0x07          # a recognisable byte in gPlaySt
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.bind(("127.0.0.1", port)); s.settimeout(0.2)
cmds = []; end = time.time() + secs
while time.time() < end:
    try: d, a = s.recvfrom(4096)
    except socket.timeout: continue
    for line in d.decode().split("\n"):
        if not line: continue
        w = line.split()
        if w[0] == "GET_STATUS":
            s.sendto(b"GET_STATUS PLAYING game_boy_advance,Fire Emblem - The Sacred Stones (Europe) (En,Fr,De,Es,It),crc32=b3005195", a)
        elif w[0] == "VERSION": s.sendto(b"VERSION 1.22.2", a)
        elif w[0] == "READ_CORE_MEMORY":
            ad, n = int(w[1], 16), int(w[2]); m, o = (ew, ad & 0xFFFFFF) if ad >> 24 == 2 else (iw, ad & 0xFFFFFF)
            s.sendto(("READ_CORE_MEMORY %x " % ad + " ".join("%02x" % b for b in m[o:o + n])).encode(), a)
        else: cmds.append(w[0])
open(log, "w").write("\n".join(cmds))
