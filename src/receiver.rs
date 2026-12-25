use std::{
    io,
    net::{SocketAddr, UdpSocket},
    sync::Mutex,
    time::{Duration, Instant},
};
use windows_sys::Win32::UI::Input::KeyboardAndMouse::{GetAsyncKeyState, VK_F12};

use crate::{
    crypto::Session,
    output::{Desktop, Pad, RUMBLE},
};
use std::sync::atomic::Ordering;

const CHUNK: usize = 900;
#[cfg(feature = "desktop")]
pub const MAX_KEYMAP: usize = 64 * 1024;
const NEUTRAL: [u8; 23] = [0; 23];

pub type Shared = Mutex<State>;
pub struct State {
    pub address: String,
    pub secret: String,
    pub xbox: bool,
    pub xbox_error: String,
    pub peer: Option<SocketAddr>,
    pub input: [u8; 23],
    pub enabled: bool,
    pub quit: bool,
    #[cfg(feature = "desktop")]
    pub error: String,
    pub rekey: bool,
    pub delivery: &'static str,
    transfer: Option<Transfer>,
    #[cfg(feature = "desktop")]
    revision: u32,
}
struct Transfer {
    to: SocketAddr,
    id: u32,
    body: Vec<u8>,
}
impl Default for State {
    fn default() -> Self {
        Self {
            address: String::new(),
            secret: String::new(),
            xbox: false,
            xbox_error: String::new(),
            peer: None,
            input: NEUTRAL,
            enabled: true,
            quit: false,
            #[cfg(feature = "desktop")]
            error: String::new(),
            rekey: false,
            delivery: "",
            transfer: None,
            #[cfg(feature = "desktop")]
            revision: 0,
        }
    }
}
impl State {
    #[cfg(feature = "desktop")]
    pub fn queue(&mut self, json: Vec<u8>) {
        let Some(to) = self.peer else {
            self.delivery = "Connect the phone and open its keymap library.";
            return;
        };
        if json.is_empty() || json.len() > MAX_KEYMAP {
            self.delivery = "Keymap must be under 64 KB.";
            return;
        }
        self.revision = self.revision.wrapping_add(1).max(1);
        self.transfer = Some(Transfer {
            to,
            id: self.revision,
            body: json,
        });
        self.delivery = "Waiting for the phone's keymap library…";
    }

    fn poll(&mut self, peer: SocketAddr, request: &[u8], reply: &mut [u8]) -> usize {
        let Some(transfer) = self
            .transfer
            .as_ref()
            .filter(|transfer| transfer.to.ip() == peer.ip())
        else {
            return 2;
        };
        let id = u32::from_be_bytes(request[..4].try_into().unwrap());
        let requested = u16::from_be_bytes(request[4..6].try_into().unwrap());
        let count = transfer.body.len().div_ceil(CHUNK) as u16;
        if transfer.id == id && requested >= count {
            self.delivery = if requested == count {
                "Keymap delivered"
            } else {
                "Phone rejected keymap"
            };
            self.transfer = None;
            return 2;
        }
        let index = if id == transfer.id { requested } else { 0 };
        let start = usize::from(index) * CHUNK;
        let chunk = &transfer.body[start..(start + CHUNK).min(transfer.body.len())];
        reply[2..6].copy_from_slice(&transfer.id.to_be_bytes());
        reply[6..8].copy_from_slice(&index.to_be_bytes());
        reply[8..10].copy_from_slice(&count.to_be_bytes());
        reply[10..10 + chunk.len()].copy_from_slice(chunk);
        self.delivery = "Sending keymap…";
        10 + chunk.len()
    }
}

#[cfg(all(test, feature = "desktop"))]
#[test]
fn keymap_chunks_repeat_until_acknowledged() {
    let peer = "192.0.2.10:10000".parse().unwrap();
    let mut state = State {
        peer: Some(peer),
        ..State::default()
    };
    let keymap = vec![42; CHUNK + 19];
    state.queue(keymap.clone());
    let mut reply = [0; 1024];
    assert_eq!(
        state.poll("192.0.2.11:10000".parse().unwrap(), &[0; 6], &mut reply),
        2
    );
    assert_eq!(state.poll(peer, &[0; 6], &mut reply), CHUNK + 10);
    assert_eq!(&reply[10..10 + CHUNK], &keymap[..CHUNK]);
    let mut request = [0; 6];
    request[..4].copy_from_slice(&reply[2..6]);
    request[5] = 1;
    assert_eq!(state.poll(peer, &request, &mut reply), 29);
    assert_eq!(state.poll(peer, &request, &mut reply), 29);
    assert_eq!(&reply[10..29], &keymap[CHUNK..]);
    request[5] = 2;
    assert_eq!(state.poll(peer, &request, &mut reply), 2);
    assert_eq!(state.delivery, "Keymap delivered");
    assert!(state.transfer.is_none());
}

pub fn run(shared: &Shared) -> io::Result<()> {
    let socket = UdpSocket::bind("0.0.0.0:47982")?;
    socket.set_read_timeout(Some(Duration::from_millis(35)))?;
    let address = UdpSocket::bind("0.0.0.0:0")
        .and_then(|probe| {
            probe.connect("192.0.2.1:80")?;
            probe.local_addr()
        })
        .map(|addr| addr.ip().to_string())
        .unwrap_or_default();
    let (mut session, secret) = Session::new();
    let (pad, xbox_error) = match Pad::connect() {
        Ok(device) => (Some(device), String::new()),
        Err(error) => (None, error),
    };
    {
        let mut state = shared.lock().unwrap();
        state.address = address;
        state.secret = secret;
        state.xbox = pad.is_some();
        state.xbox_error = xbox_error;
        #[cfg(not(feature = "desktop"))]
        println!(
            "PC address {} | Session key {}",
            state.address, state.secret
        );
    }
    let mut desktop = Desktop::default();
    let mut latest = 0;
    let mut last_input: Option<Instant> = None;
    let mut last_peer: Option<Instant> = None;
    let mut buffer = [0; 1024];
    let result = loop {
        {
            let mut state = shared.lock().unwrap();
            if state.quit {
                break Ok(());
            }
            if state.rekey {
                (session, state.secret) = Session::new();
                desktop.apply(&NEUTRAL, &pad);
                state.rekey = false;
                state.peer = None;
                state.input = NEUTRAL;
                state.transfer = None;
                state.delivery = "";
                latest = 0;
                last_input = None;
                last_peer = None;
            }
            if unsafe { GetAsyncKeyState(VK_F12 as i32) } < 0 {
                state.enabled = false;
            }
            if (!state.enabled
                || last_input.is_some_and(|t| t.elapsed() >= Duration::from_millis(250)))
                && last_input.take().is_some()
            {
                desktop.apply(&NEUTRAL, &pad);
            }
            if last_peer.is_some_and(|t| t.elapsed() >= Duration::from_millis(250)) {
                state.input = NEUTRAL;
            }
            if last_peer.is_some_and(|t| t.elapsed() >= Duration::from_secs(2)) {
                state.peer = None;
            }
        }
        let (size, peer) = match socket.recv_from(&mut buffer) {
            Ok(r) => r,
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::WouldBlock
                        | io::ErrorKind::TimedOut
                        | io::ErrorKind::ConnectionReset
                ) =>
            {
                continue;
            }
            Err(error) => break Err(error),
        };
        if !matches!(size, 51 | 34) {
            continue;
        }
        let sequence = u64::from_be_bytes(buffer[..8].try_into().unwrap());
        if sequence <= latest || buffer[0] & 128 != 0 || !session.crypt(false, &mut buffer[..size])
        {
            continue;
        }
        let mut state = shared.lock().unwrap();
        if state.peer.is_some_and(|current| current != peer) {
            // A phone can return with a new UDP source port after reconnecting.
            if state.peer.unwrap().ip() != peer.ip() {
                continue;
            }
        }
        latest = sequence;
        last_peer = Some(Instant::now());
        state.peer = Some(peer);
        let mut reply = [0u8; 1024];
        reply[..12].copy_from_slice(&buffer[..12]);
        reply[0] |= 128;
        reply[12] = RUMBLE.load(Ordering::Relaxed);
        reply[13] = pad.is_some() as u8;
        let payload = if size == 51 {
            state.input.copy_from_slice(&buffer[12..35]);
            if state.enabled {
                desktop.apply(&state.input, &pad);
                last_input = Some(Instant::now());
            }
            2
        } else {
            state.input = NEUTRAL;
            state.poll(peer, &buffer[12..18], &mut reply[12..])
        };
        drop(state);
        let response = &mut reply[..28 + payload];
        if session.crypt(true, response) {
            let _ = socket.send_to(response, peer);
        }
    };
    desktop.apply(&NEUTRAL, &pad);
    result
}
