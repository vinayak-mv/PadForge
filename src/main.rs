#![cfg_attr(all(feature = "desktop", not(test)), windows_subsystem = "windows")]
mod crypto;
#[cfg(feature = "desktop")]
mod desktop;
mod output;
mod receiver;

fn main() {
    #[cfg(feature = "desktop")]
    if let Err(error) = desktop::run() {
        let message: Vec<u16> = error.to_string().encode_utf16().chain([0]).collect();
        unsafe {
            windows_sys::Win32::UI::WindowsAndMessaging::MessageBoxW(
                std::ptr::null_mut(),
                message.as_ptr(),
                windows_sys::core::w!("PadForge"),
                windows_sys::Win32::UI::WindowsAndMessaging::MB_ICONERROR,
            );
        }
    }
    #[cfg(not(feature = "desktop"))]
    {
        let shared = receiver::Shared::default();
        let _ = receiver::run(&shared);
    }
}
