mod crypto;
mod output;
use std::{
    net::UdpSocket,
    sync::atomic::Ordering,
    time::{Duration, Instant},
};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_F12};

fn main() -> std::io::Result<()> {
    let socket = UdpSocket::bind("0.0.0.0:47982")?;
    socket.set_read_timeout(Some(Duration::from_millis(40)))?;
    println!("PADFORGE   /   UDP 47982   /   Hold F12 to stop and release inputs");
    if let Ok(probe) = UdpSocket::bind("0.0.0.0:0")
        && probe.connect("192.0.2.1:80").is_ok()
    {
        println!("PC address    {}", probe.local_addr()?.ip());
    }
    let session = crypto::Session::new();
    println!("Keyboard and mouse ready.");
    let pad = match output::Pad::connect() {
        Ok(device) => {
            println!("Xbox 360 ready");
            Some(device)
        }
        Err(error) => {
            eprintln!("Xbox 360 unavailable. {error}");
            None
        }
    };
    let mut desktop = output::Desktop::default();
    let mut latest = 0;
    let mut last = None::<Instant>;
    let mut buf = [0; 512];
    let result = loop {
        if unsafe { GetAsyncKeyState(VK_F12 as i32) } < 0 {
            break Ok(());
        }
        if last.is_some_and(|t| t.elapsed() > Duration::from_millis(250)) {
            desktop.apply(&[0; 23], &pad);
            last = None;
            println!("Link idle. Inputs released.");
        }
        match socket.recv_from(&mut buf) {
            Ok((51, addr)) => {
                let seq = u64::from_be_bytes(buf[..8].try_into().unwrap());
                if seq <= latest || buf[0] & 128 != 0 || !session.crypt(false, &mut buf[..51]) {
                    continue;
                }
                latest = seq;
                if last.is_none() {
                    println!("Receiving from {addr}")
                }
                last = Some(Instant::now());
                desktop.apply(&buf[12..35], &pad);
                // Reserve the high nonce bit for receiver acknowledgements.
                buf[0] |= 128;
                buf[12] = output::RUMBLE.load(Ordering::Relaxed);
                buf[13] = pad.is_some() as u8;
                if session.crypt(true, &mut buf[..30]) {
                    let _ = socket.send_to(&buf[..30], addr);
                }
            }
            Ok(_) => {}
            Err(e)
                if matches!(
                    e.kind(),
                    std::io::ErrorKind::WouldBlock
                        | std::io::ErrorKind::TimedOut
                        | std::io::ErrorKind::ConnectionReset
                ) => {}
            Err(e) => break Err(e),
        }
    };
    desktop.apply(&[0; 23], &pad);
    result
}
