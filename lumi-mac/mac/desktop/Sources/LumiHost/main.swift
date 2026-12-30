import AppKit
import Foundation

final class LumiHost: NSObject, NSApplicationDelegate {
    let folder = FileManager.default.homeDirectoryForCurrentUser
        .appendingPathComponent("Library/Application Support/Lumi")
    let display = Display()
    private var item: NSStatusItem!
    private var agent: Process?
    private var state = "starting"
    private var peerCode = ""
    private var hostID = ""
    private var pairing: URL { folder.appendingPathComponent("build/lan/command") }
    private var running = true
    private var lastSent = ""
    private var lastSeen = Date.distantPast
    private var requests = 0
    private var acknowledged = 0
    private var rate = 0
    private var transport = ""
    private let binaryOut = DispatchQueue(label: "home.tvvoice.Lumi.pipe")
    private var watchdog: Timer?
    private var lastPermission = false
    private var lastPermissionCheck = Date.distantPast

    func applicationDidFinishLaunching(_ n: Notification) {
        signal(SIGPIPE, SIG_IGN)
        do {
            try FileManager.default.createDirectory(at:folder.appendingPathComponent("build/lan"),
                withIntermediateDirectories:true,attributes:[.posixPermissions:0o700])
            FileManager.default.createFile(atPath:folder.appendingPathComponent(".lumi-tv").path, contents:nil)
        } catch { NSApp.terminate(nil); return }
        item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
        // Load the product artwork once. Sharing changes the title, never the mark.
        if let url = Bundle.main.url(forResource: "Lumi", withExtension: "icns"),
           let logo = NSImage(contentsOf: url) {
            logo.size = NSSize(width: 18, height: 18)
            logo.isTemplate = false
            logo.accessibilityDescription = "Lumi"
            item.button?.image = logo
            item.button?.imagePosition = .imageLeading
        }
        display.onChange = { [weak self] in self?.refresh() }
        lastPermission = display.permitted
        refresh()
        watchdog = Timer(timeInterval: 0.7, repeats: true) { [weak self] _ in self?.tick() }
        RunLoop.main.add(watchdog!, forMode: .common)
        start()
    }
    func applicationWillTerminate(_ n: Notification) {
        running = false
        display.reset()
        if let agent, agent.isRunning { agent.terminate() }
        state="stopped"
        refresh()
    }

    private func tick() {
        display.tick()
        if Date().timeIntervalSince(lastPermissionCheck) > 8 {
            lastPermissionCheck=Date()
            let allowed=display.permitted
            if allowed != lastPermission {
                lastPermission = allowed
                if !allowed { display.stopCurrent() }
                refresh()
            }
        }
        if Date().timeIntervalSince(lastSeen) > 22 && ["ready","voice","view"].contains(state) {
            state="waiting"; refresh()
        }
        if display.active { refresh() }
    }

    private func refresh() {
        let active=display.active
        let connected=["voice","ready","view"].contains(state)
        let statusText: String
        switch state {
        case "ready","voice","view":statusText="电视已连接 · 加密直连"
        case "unpaired":statusText="在电视打开 Lumi，开始配对"
        case "busy":statusText="另一条语音连接正在使用"
        case "waiting":statusText="等待电视，自动重连中"
        case "failed":statusText="服务异常，准备重试"
        case "stopped":statusText="已停止"
        default:statusText="正在连接电视…"
        }
        let text=active ? "正在向电视共享屏幕" : statusText
        let signature="\(hostID) \(peerCode) \(text) \(display.privacy) \(lastPermission) \(state)"
        if signature != lastSent {
            lastSent=signature
            item.button?.title = active ? " Lumi · 共享中" : " Lumi"
            item.button?.toolTip="Lumi · "+text
            item.button?.setAccessibilityLabel("Lumi · "+text)
            let menu=NSMenu()
            func add(_ title:String, _ selector: Selector?=nil) {
                let entry=NSMenuItem(title:title,action:selector,keyEquivalent:"")
                entry.target=self
                menu.addItem(entry)
            }
            add("Lumi " + (hostID.isEmpty ? "" : "· " + hostID + "   ") + "1.0")
            add(statusText)
            if state=="unpaired" {
                if peerCode.isEmpty {
                    add("允许配对（90 秒）",#selector(openPair))
                } else {
                    if peerCode=="open" {add("在电视上选择这台 Mac")}
                    else if peerCode=="accepted" {add("等待电视确认")}
                    else {add("数字相同，确认配对  " + peerCode, #selector(approvePair))}
                    add("取消配对请求",#selector(cancelPair))
                }
            } else if connected || state=="waiting" {
                add("移除已配对电视…",#selector(forgetTV))
            }
            menu.addItem(.separator())
            add(active ? "正在向电视共享桌面" : "未共享桌面")
            menu.addItem(.separator())
            if active { add("停止本次共享",#selector(stopScreen)) }
            add(display.privacy ? "允许电视查看桌面" : "暂停桌面共享",#selector(toggleShare))
            add(lastPermission ? "屏幕录制权限设置…" : "授权屏幕录制…",#selector(authorize))
            menu.addItem(.separator())
            add("退出 Lumi",#selector(quit))
            item.menu=menu
        }
        let diag:[String:Any] = ["connection":"wss","state":state,"connected":connected,"screenAllowed":lastPermission,
            "transport":transport,"acknowledged":acknowledged,"targetMbps":rate,
            "size":display.size,"codec":display.mode,"bytes":display.bytesSent,
            "sharing":active,"frames":display.framesSent,"displays":display.count,"paused":display.privacy,
            "updated":Int(Date().timeIntervalSince1970),"requests":requests,"pid":ProcessInfo.processInfo.processIdentifier]
        if let bytes=try? JSONSerialization.data(withJSONObject:diag,options:[.sortedKeys]) {
            try? bytes.write(to:folder.appendingPathComponent("build/status.json"),options:.atomic)
        }
    }
    private func command(_ value:String) {
        do {
            try Data(value.utf8).write(to:pairing,options:.atomic)
        } catch { NSSound.beep() }
    }
    @objc private func openPair() {command("open")}
    @objc private func cancelPair() {command("cancel")}
    @objc private func approvePair() {
        guard peerCode.count==6,peerCode.allSatisfy({$0.isNumber}) else {return}
        let code=peerCode
        let ask=NSAlert()
        ask.messageText="电视上也显示 " + code + " 吗？"
        ask.informativeText="配对后，这台电视可以使用 Mac 上的 Codex 会话，并在你授权后查看桌面。"
        ask.addButton(withTitle:"确认配对")
        ask.addButton(withTitle:"取消")
        NSApp.activate(ignoringOtherApps:true)
        let approved=ask.runModal() == .alertFirstButtonReturn
        if peerCode==code {command(approved ? "accept "+code : "cancel")}
    }
    @objc private func forgetTV() {
        let ask=NSAlert()
        ask.messageText="移除这台电视？"
        ask.informativeText="将立即断开语音和共享，重新使用需要两边确认。"
        ask.addButton(withTitle:"取消")
        ask.addButton(withTitle:"移除")
        NSApp.activate(ignoringOtherApps:true)
        if ask.runModal() == .alertSecondButtonReturn {
            display.reset()
            command("forget")
        }
    }
    @objc private func stopScreen() {display.stopCurrent()}
    @objc private func toggleShare() {display.pause(!display.privacy)}
    @objc private func quit() {NSApp.terminate(nil)}
    @objc private func authorize() {
        if !CGPreflightScreenCaptureAccess() {
            _ = CGRequestScreenCaptureAccess()
        }
        if let url=URL(string:"x-apple.systempreferences:com.apple.preference.security?Privacy_ScreenCapture") {
            NSWorkspace.shared.open(url)
        }
        lastPermission=display.permitted
        refresh()
    }
    private func retry() {
        if !running {return}
        state="failed";refresh()
        DispatchQueue.main.asyncAfter(deadline:.now()+7) { [weak self] in self?.start() }
    }
    private func start() {
        guard running, agent==nil else {return}
        let proc=Process()
        let pipe=Pipe(), control=Pipe()
        proc.standardInput=pipe
        proc.standardOutput=control
        proc.standardError=FileHandle.nullDevice
        proc.currentDirectoryURL=folder
        proc.executableURL=Bundle.main.bundleURL.appendingPathComponent("Contents/MacOS/LumiLink")
        let home=FileManager.default.homeDirectoryForCurrentUser.path
        var env=ProcessInfo.processInfo.environment
        env["PATH"]="\(home)/.local/bin:/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin"
        env["LUMI_VIDEO"]="1"
        env["PYTHONUNBUFFERED"]="1"
        env["PYINSTALLER_RESET_ENVIRONMENT"]="1"
        env["PYTHONNOUSERSITE"]="1"
        env["PYTHONDONTWRITEBYTECODE"]="1"
        proc.environment=env
        proc.terminationHandler={ [weak self] stopped in
            DispatchQueue.main.async {
                guard let self, self.agent === stopped else {return}
                self.agent=nil
                self.display.reset()
                self.retry()
            }
        }
        do { try proc.run() } catch {retry();return}
        self.agent=proc
        let input=control.fileHandleForReading, output=pipe.fileHandleForWriting
        DispatchQueue.global(qos:.userInitiated).async { [weak self] in
            var buffer=Data()
            while true {
                let chunk=input.availableData
                if chunk.isEmpty {break}
                buffer.append(chunk)
                while let newline=buffer.firstIndex(of:10) {
                    let line=String(decoding:buffer[..<newline],as:UTF8.self)
                    buffer.removeSubrange(...newline)
                    DispatchQueue.main.async {
                        guard let self, self.agent === proc else {return}
                        self.handle(line, output)
                    }
                }
                if buffer.count>8192 {buffer.removeAll()}
            }
        }
    }
    private func handle(_ line:String,_ output:FileHandle) {
        let args=line.split(separator:" ")
        guard args.count>=2, args[0]=="LUMI" else {return}
        lastSeen=Date()
        if args[1]=="identity" && args.count==3 {
            hostID=String(args[2])
            peerCode=""
            refresh()
        } else if args[1]=="pair" && args.count==3 {
            peerCode=args[2]=="clear" ? "" : String(args[2])
            refresh()
        } else if args[1]=="status" && args.count==3 {
            state=String(args[2])
            if state != "view" && display.active {display.reset()}
            refresh()
        } else if args[1]=="display",args.count==5,let frames=Int(args[3]),let mbps=Int(args[4]) {
            transport=String(args[2])
            acknowledged=frames
            rate=mbps
        } else if args[1]=="stop" {
            display.reset()
            if state=="view" { state="ready";refresh() }
        } else if args[1]=="frame", (4...5).contains(args.count),args[2].count==32,
                  let index=Int(args[3]),(0..<64).contains(index) {
            let rate = args.count==5 ? (Int(args[4]) ?? 0) : 0
            requests+=1
            display.pull(id:String(args[2]),screen:index,rate:min(40,max(0,rate))) { [weak self] length,data in
                guard let self else {return}
                var size=length.bigEndian
                var count=Int32(self.display.count).bigEndian
                var header=Data(bytes:&size,count:4)
                header.append(Data(bytes:&count,count:4))
                let bytes=header
                self.binaryOut.async {
                    do {
                        try output.write(contentsOf:bytes)
                        if let data {try output.write(contentsOf:data)}
                    } catch { /* The child exited and owns this pipe. */ }
                }
            }
        }
    }
}

let application=NSApplication.shared
let delegate=LumiHost()
application.delegate=delegate
application.setActivationPolicy(.accessory)
application.run()
