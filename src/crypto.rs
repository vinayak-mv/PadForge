use std::ptr::{null, null_mut};
use windows_sys::Win32::Security::Cryptography::*;

pub struct Session(BCRYPT_KEY_HANDLE);

impl Session {
    pub fn new() -> Self {
        let mut secret = [0u8; 16];
        let mut alg = null_mut();
        let mut key = null_mut();
        unsafe {
            assert_eq!(
                BCryptGenRandom(
                    null_mut(),
                    secret.as_mut_ptr(),
                    16,
                    BCRYPT_USE_SYSTEM_PREFERRED_RNG
                ),
                0
            );
            assert_eq!(
                BCryptOpenAlgorithmProvider(&mut alg, BCRYPT_AES_ALGORITHM, null(), 0),
                0
            );
            let mode: Vec<_> = "ChainingModeGCM\0".encode_utf16().collect();
            assert_eq!(
                BCryptSetProperty(
                    alg,
                    BCRYPT_CHAINING_MODE,
                    mode.as_ptr().cast(),
                    (mode.len() * 2) as u32,
                    0
                ),
                0
            );
            assert_eq!(
                BCryptGenerateSymmetricKey(alg, &mut key, null_mut(), 0, secret.as_ptr(), 16, 0),
                0
            );
            BCryptCloseAlgorithmProvider(alg, 0);
        }
        print!("Session key   ");
        for b in secret {
            print!("{b:02x}");
        }
        println!();
        Self(key)
    }

    // Wire order is nonce, ciphertext, 128-bit GCM tag, matching Android Cipher.
    pub fn crypt(&self, encrypt: bool, packet: &mut [u8]) -> bool {
        let (nonce, rest) = packet.split_at_mut(12);
        let (body, tag) = rest.split_at_mut(rest.len() - 16);
        let mut info = BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO {
            cbSize: size_of::<BCRYPT_AUTHENTICATED_CIPHER_MODE_INFO>() as u32,
            dwInfoVersion: 1,
            pbNonce: nonce.as_mut_ptr(),
            cbNonce: 12,
            pbTag: tag.as_mut_ptr(),
            cbTag: 16,
            ..Default::default()
        };
        let len = body.len() as u32;
        let mut written = 0;
        let op = if encrypt {
            BCryptEncrypt
        } else {
            BCryptDecrypt
        };
        let result = unsafe {
            op(
                self.0,
                body.as_ptr(),
                len,
                (&raw mut info).cast(),
                null_mut(),
                0,
                body.as_mut_ptr(),
                len,
                &mut written,
                0,
            )
        };
        result == 0 && written == len
    }
}
impl Drop for Session {
    fn drop(&mut self) {
        unsafe {
            BCryptDestroyKey(self.0);
        }
    }
}

#[test]
fn rejects_tampering() {
    let session = Session::new();
    let mut frame = [42; 51];
    assert!(session.crypt(true, &mut frame));
    let mut bad = frame;
    bad[14] ^= 1;
    assert!(!session.crypt(false, &mut bad));
    assert!(session.crypt(false, &mut frame));
    assert_eq!(&frame[12..35], &[42; 23]);
}
