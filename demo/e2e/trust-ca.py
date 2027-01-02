"""Creates a throwaway NSS database that trusts the demo certificate authority, for Chromium and Firefox with temporary HOMEs.

certutil is not required: the calls go to the libnss3 that the browsers need anyway. Writes only into the given
directory, never into the real ~/.pki or the system store.

Usage: python3 -I trust-ca.py <database directory> <ca.crt>
"""
import ctypes
import os
import ssl
import sys


class Trust(ctypes.Structure):
    _fields_ = [("ssl", ctypes.c_uint), ("email", ctypes.c_uint), ("signing", ctypes.c_uint)]


class Item(ctypes.Structure):
    _fields_ = [("type", ctypes.c_int), ("data", ctypes.c_char_p), ("len", ctypes.c_uint)]


def main(directory, certificate):
    nss = ctypes.CDLL("libnss3.so")

    def function(name, result, *arguments):
        f = getattr(nss, name)
        f.restype = result
        f.argtypes = list(arguments)
        return f

    ptr, text, number = ctypes.c_void_p, ctypes.c_char_p, ctypes.c_int
    init = function("NSS_InitReadWrite", number, text)
    slot_of = function("PK11_GetInternalKeySlot", ptr)
    need_init = function("PK11_NeedUserInit", number, ptr)
    init_pin = function("PK11_InitPin", number, ptr, text, text)
    new_certificate = function("CERT_NewTempCertificate", ptr, ptr, ctypes.POINTER(Item), text, number, number)
    import_cert = function("PK11_ImportCert", number, ptr, ptr, ctypes.c_ulong, text, number)
    decode_trust = function("CERT_DecodeTrustString", number, ctypes.POINTER(Trust), text)
    default_db = function("CERT_GetDefaultCertDB", ptr)
    change_trust = function("CERT_ChangeCertTrust", number, ptr, ptr, ctypes.POINTER(Trust))
    destroy = function("CERT_DestroyCertificate", None, ptr)
    free_slot = function("PK11_FreeSlot", None, ptr)
    shutdown = function("NSS_Shutdown", number)

    def check(status, step):
        if status != 0:
            sys.exit(f"NSS: {step} failed")

    os.makedirs(directory, mode=0o700, exist_ok=True)
    check(init(f"sql:{directory}".encode()), "opening the database")
    slot = slot_of()
    if need_init(slot):
        check(init_pin(slot, None, b""), "initialising the database")
    with open(certificate, encoding="ascii") as file:
        der = ssl.PEM_cert_to_DER_cert(file.read().strip())
    # type 0 (siBuffer); not permanent yet, the import below stores it; 1 = copy the bytes.
    cert = new_certificate(default_db(), ctypes.byref(Item(0, der, len(der))), None, 0, 1)
    if not cert:
        sys.exit("NSS: reading the certificate failed")
    check(import_cert(slot, cert, 0, b"devcafe-demo-e2e", 0), "importing the certificate")
    # "C,,": trusted certificate authority for TLS servers only.
    trust = Trust()
    check(decode_trust(ctypes.byref(trust), b"C,,"), "decoding the trust flags")
    check(change_trust(default_db(), cert, ctypes.byref(trust)), "setting the trust")
    destroy(cert)
    free_slot(slot)
    check(shutdown(), "closing the database")


if __name__ == "__main__":
    main(*sys.argv[1:])
