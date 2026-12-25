use std::{
    ffi::c_void,
    os::windows::ffi::OsStrExt,
    sync::atomic::{AtomicU8, Ordering},
};
use windows_sys::Win32::{System::LibraryLoader::*, UI::Input::KeyboardAndMouse::*};

type Handle = *mut c_void;
#[repr(C)]
#[derive(Default, Copy, Clone)]
pub struct Report {
    buttons: u16,
    lt: u8,
    rt: u8,
    axes: [i16; 4],
}
pub static RUMBLE: AtomicU8 = AtomicU8::new(0);
unsafe extern "system" fn feedback(_: Handle, _: Handle, large: u8, small: u8, _: u8, _: Handle) {
    RUMBLE.store(large.max(small), Ordering::Relaxed);
}
pub struct Pad {
    client: Handle,
    target: Handle,
    update: unsafe extern "C" fn(Handle, Handle, Report) -> u32,
}
impl Pad {
    // Only load the explicitly installed x64 client next to our executable.
    pub fn connect() -> Result<Self, String> {
        let path = std::env::current_exe()
            .map_err(|e| e.to_string())?
            .with_file_name("ViGEmClient.dll");
        let wide: Vec<u16> = path.as_os_str().encode_wide().chain([0]).collect();
        unsafe {
            let lib = LoadLibraryExW(
                wide.as_ptr(),
                std::ptr::null_mut(),
                LOAD_LIBRARY_SEARCH_SYSTEM32 | LOAD_LIBRARY_SEARCH_DLL_LOAD_DIR,
            );
            if lib.is_null() {
                let error = std::io::Error::last_os_error();
                return Err(format!(
                    "Could not load {}. Keep the x64 DLL beside padforge.exe. {error}",
                    path.display()
                ));
            }
            macro_rules! function {
                ($name:literal,$ty:ty) => {
                    std::mem::transmute::<unsafe extern "system" fn() -> isize, $ty>(
                        GetProcAddress(lib, concat!($name, "\0").as_ptr())
                            .ok_or_else(|| format!("ViGEmClient.dll lacks {}", $name))?,
                    )
                };
            }
            let alloc = function!("vigem_alloc", unsafe extern "C" fn() -> Handle);
            let connect = function!("vigem_connect", unsafe extern "C" fn(Handle) -> u32);
            let create = function!("vigem_target_x360_alloc", unsafe extern "C" fn() -> Handle);
            let add = function!(
                "vigem_target_add",
                unsafe extern "C" fn(Handle, Handle) -> u32
            );
            let update = function!(
                "vigem_target_x360_update",
                unsafe extern "C" fn(Handle, Handle, Report) -> u32
            );
            let notify = function!(
                "vigem_target_x360_register_notification",
                unsafe extern "C" fn(
                    Handle,
                    Handle,
                    unsafe extern "system" fn(Handle, Handle, u8, u8, u8, Handle),
                    Handle,
                ) -> u32
            );
            let client = alloc();
            if client.is_null() {
                return Err("ViGEm client allocation failed".into());
            }
            let status = connect(client);
            if status != 0x20000000 {
                return Err(format!(
                    "Cannot connect to ViGEmBus (0x{status:08X}). Check the bus driver."
                ));
            }
            let target = create();
            if target.is_null() {
                return Err("Xbox target allocation failed".into());
            }
            let status = add(client, target);
            if status != 0x20000000 {
                return Err(format!(
                    "ViGEmBus could not add the Xbox controller (0x{status:08X})"
                ));
            }
            let status = notify(client, target, feedback, std::ptr::null_mut());
            if status != 0x20000000 {
                eprintln!("Rumble unavailable (0x{status:08X})");
            }
            Ok(Self {
                client,
                target,
                update,
            })
        }
    }
}

#[derive(Default)]
pub struct Desktop {
    keys: [u8; 8],
    buttons: u8,
}
fn send(input: INPUT) -> bool {
    unsafe { SendInput(1, &input, size_of::<INPUT>() as i32) == 1 }
}
fn mouse(flags: u32, dx: i32, dy: i32) -> bool {
    send(INPUT {
        r#type: INPUT_MOUSE,
        Anonymous: INPUT_0 {
            mi: MOUSEINPUT {
                dx,
                dy,
                dwFlags: flags,
                ..Default::default()
            },
        },
    })
}
impl Desktop {
    pub fn apply(&mut self, frame: &[u8], pad: &Option<Pad>) {
        if let Some(device) = pad {
            let report = Report {
                buttons: u16::from_le_bytes([frame[0], frame[1]]),
                lt: frame[2],
                rt: frame[3],
                axes: std::array::from_fn(|i| {
                    i16::from_le_bytes([frame[4 + i * 2], frame[5 + i * 2]])
                }),
            };
            unsafe {
                (device.update)(device.client, device.target, report);
            }
        }
        if frame[12] != 0 || frame[13] != 0 {
            mouse(
                MOUSEEVENTF_MOVE,
                frame[12] as i8 as i32,
                frame[13] as i8 as i32,
            );
        }
        for (mask, down, up) in [
            (1, MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP),
            (2, MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP),
            (4, MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP),
        ] {
            if (self.buttons ^ frame[14]) & mask != 0
                && mouse(if frame[14] & mask != 0 { down } else { up }, 0, 0)
            {
                self.buttons ^= mask;
            }
        }
        let wanted = &frame[15..23];
        for code in self.keys.into_iter().chain(wanted.iter().copied()) {
            if code == 0 {
                continue;
            }
            let on = wanted.contains(&code);
            if self.keys.contains(&code) == on {
                continue;
            }
            let flags = if on { 0 } else { KEYEVENTF_KEYUP };
            if send(INPUT {
                r#type: INPUT_KEYBOARD,
                Anonymous: INPUT_0 {
                    ki: KEYBDINPUT {
                        wVk: code.into(),
                        dwFlags: flags,
                        ..Default::default()
                    },
                },
            }) {
                if on {
                    if let Some(slot) = self.keys.iter_mut().find(|k| **k == 0) {
                        *slot = code
                    }
                } else {
                    self.keys
                        .iter_mut()
                        .filter(|k| **k == code)
                        .for_each(|k| *k = 0)
                }
            }
        }
    }
}
