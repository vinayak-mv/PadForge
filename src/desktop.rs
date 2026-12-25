use crate::receiver::{self, Shared};
use raw_window_handle::{
    HandleError, HasWindowHandle, RawWindowHandle, Win32WindowHandle, WindowHandle,
};
use serde_json::{Value, json};
use std::{
    error::Error,
    io,
    num::NonZeroIsize,
    ptr::null_mut,
    sync::{
        Arc,
        atomic::{AtomicBool, Ordering},
    },
    thread,
};
use windows_sys::Win32::{
    Foundation::{HWND, LPARAM, LRESULT, WPARAM},
    System::LibraryLoader::GetModuleHandleW,
    UI::WindowsAndMessaging::*,
};
use windows_sys::core::w;
use wry::{
    WebContext, WebViewBuilder,
    http::{Response, StatusCode},
};

const PAGE: &str = "http://padforge.localhost/";
const UPDATE: usize = 1;

struct Window(HWND);
impl HasWindowHandle for Window {
    fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
        let hwnd = NonZeroIsize::new(self.0 as isize).ok_or(HandleError::Unavailable)?;
        Ok(unsafe {
            WindowHandle::borrow_raw(RawWindowHandle::Win32(Win32WindowHandle::new(hwnd)))
        })
    }
}

unsafe extern "system" fn window_proc(hwnd: HWND, msg: u32, wp: WPARAM, lp: LPARAM) -> LRESULT {
    unsafe {
        match msg {
            WM_CLOSE => {
                PostQuitMessage(0);
                0
            }
            _ => DefWindowProcW(hwnd, msg, wp, lp),
        }
    }
}

pub fn run() -> Result<(), Box<dyn Error>> {
    let instance = unsafe { GetModuleHandleW(std::ptr::null()) };
    let class = w!("PadForgeWindow");
    let config = WNDCLASSW {
        lpfnWndProc: Some(window_proc),
        lpszClassName: class,
        hInstance: instance,
        hCursor: unsafe { LoadCursorW(null_mut(), IDC_ARROW) },
        ..Default::default()
    };
    if unsafe { RegisterClassW(&config) } == 0 {
        return Err(io::Error::last_os_error().into());
    }
    let hwnd = unsafe {
        CreateWindowExW(
            0,
            class,
            w!("PadForge"),
            // The WebView draws the caption. Keep the native resize frame and system menu.
            (WS_OVERLAPPEDWINDOW & !WS_CAPTION) | WS_CLIPCHILDREN,
            CW_USEDEFAULT,
            CW_USEDEFAULT,
            1320,
            900,
            null_mut(),
            null_mut(),
            instance,
            std::ptr::null(),
        )
    };
    if hwnd.is_null() {
        return Err(io::Error::last_os_error().into());
    }
    let window = Window(hwnd);
    let shared = Arc::new(Shared::default());
    let commands = Arc::clone(&shared);
    let ready = Arc::new(AtomicBool::new(false));
    let page_ready = Arc::clone(&ready);
    let qr = std::env::current_exe()
        .ok()
        .and_then(|path| std::fs::read(path.with_file_name("qrcode.js")).ok())
        .unwrap_or_default();
    let data = std::env::var_os("LOCALAPPDATA").map(|path| {
        std::path::PathBuf::from(path)
            .join("PadForge")
            .join("WebView")
    });
    let mut context = WebContext::new(data);
    let web = WebViewBuilder::new_with_web_context(&mut context)
        .with_url("padforge://localhost/")
        .with_navigation_handler(|url| url == PAGE || url == "padforge://localhost/")
        .with_custom_protocol("padforge".into(), move |_, request| {
            if request.uri().path() == "/qrcode.js" {
                return Response::builder()
                    .header("Content-Type", "text/javascript")
                    .body(std::borrow::Cow::Owned(qr.clone()))
                    .unwrap();
            }
            let asset: (&str, &[u8]) = match request.uri().path() {
                "/" => ("text/html", include_bytes!("../studio/index.html")),
                "/style.css" => ("text/css", include_bytes!("../studio/style.css")),
                "/font.css" => ("text/css", include_bytes!("../studio/font.css")),
                "/engine.js" => ("text/javascript", include_bytes!("../studio/engine.js")),
                "/app.js" => ("text/javascript", include_bytes!("../studio/app.js")),
                "/library.js" => ("text/javascript", include_bytes!("../studio/library.js")),
                "/desktop.js" => ("text/javascript", include_bytes!("../studio/desktop.js")),
                _ => {
                    return Response::builder()
                        .status(StatusCode::NOT_FOUND)
                        .body(Vec::new().into())
                        .unwrap();
                }
            };
            Response::builder()
                .header("Content-Type", asset.0)
                .body(std::borrow::Cow::Borrowed(asset.1))
                .unwrap()
        })
        .with_ipc_handler(move |request| {
            let body = request.body();
            if body.len() > receiver::MAX_KEYMAP + 256 {
                return;
            }
            let Ok(command) = serde_json::from_str::<Value>(body) else {
                return;
            };
            if let Some(action) = command["window"].as_str() {
                let system_command = match action {
                    "minimize" => SC_MINIMIZE,
                    "toggleMaximized" => {
                        if unsafe { IsZoomed(hwnd) } != 0 {
                            SC_RESTORE
                        } else {
                            SC_MAXIMIZE
                        }
                    }
                    "close" => SC_CLOSE,
                    _ => return,
                };
                // Let the native message loop handle the command after the IPC callback.
                unsafe { PostMessageW(hwnd, WM_SYSCOMMAND, system_command as usize, 0) };
                return;
            }
            if command["type"] == "ready" {
                page_ready.store(true, Ordering::Relaxed);
                return;
            }
            let mut state = commands.lock().unwrap();
            match command["type"].as_str() {
                Some("output") => {
                    if let Some(enabled) = command["enabled"].as_bool() {
                        state.enabled = enabled;
                    }
                }
                Some("share") => {
                    if let Some(layout) = command["layout"].as_object() {
                        if let Ok(json) = serde_json::to_vec(layout) {
                            state.queue(json);
                        }
                    }
                }
                Some("disconnect") => state.rekey = true,
                _ => {}
            }
        })
        .build(&window)?;

    let worker_state = Arc::clone(&shared);
    let worker = thread::spawn(move || {
        if let Err(error) = receiver::run(&worker_state) {
            worker_state.lock().unwrap().error = error.to_string();
        }
    });

    unsafe {
        ShowWindow(hwnd, SW_SHOW);
        SetTimer(hwnd, UPDATE, 80, None);
    }
    let mut msg = MSG::default();
    let mut previous = String::new();
    let mut page_loaded = false;
    while unsafe { GetMessageW(&mut msg, null_mut(), 0, 0) } > 0 {
        if msg.message == WM_TIMER && msg.wParam == UPDATE {
            if ready.swap(false, Ordering::Relaxed) {
                page_loaded = true;
                previous.clear();
            }
            if !page_loaded {
                continue;
            }
            let state = shared.lock().unwrap();
            let snapshot = json!({
                "address": state.address,
                "secret": state.secret,
                "xbox": state.xbox,
                "xboxError": state.xbox_error,
                "peer": state.peer.map(|peer| peer.ip().to_string()),
                "input": if state.peer.is_some() { state.input } else { [0; 23] },
                "enabled": state.enabled,
                "error": state.error,
                "delivery": state.delivery,
                "maximized": unsafe { IsZoomed(hwnd) } != 0,
            })
            .to_string();
            drop(state);
            if snapshot != previous {
                let script = format!("window.desktopStatus?.({snapshot})");
                let _ = web.evaluate_script(&script);
                previous = snapshot;
            }
        }
        unsafe {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
    }
    shared.lock().unwrap().quit = true;
    let _ = worker.join();
    drop(web);
    unsafe {
        DestroyWindow(hwnd);
    }
    Ok(())
}
