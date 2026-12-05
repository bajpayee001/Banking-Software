// ========================================================
// Multi-Threaded Banking Portal - Frontend Controller
// ========================================================

const AUTH_STORAGE_KEY = "bank_jwt_token";

let currentReports = [];
let allAccounts = [];
let myAccounts = [];
let cachedHistory = [];
let atmCards = [];
let atmTerminals = [];
let historyFilter = "ALL";
let currentUser = null;
let stompSocket = null;
let wsReconnectTimer = null;

document.addEventListener("DOMContentLoaded", () => {
    generateRandomTxnId();
    generateAtmTxnId();
    restoreSession();
});

// --------------------------------------------------------
// Centralized Authenticated Fetch Helper
// --------------------------------------------------------
function getAuthToken() {
    return localStorage.getItem(AUTH_STORAGE_KEY);
}

async function apiFetch(url, options = {}) {
    const token = getAuthToken();
    const headers = { ...(options.headers || {}) };
    if (token) {
        headers["Authorization"] = `Bearer ${token}`;
    }
    const response = await fetch(url, { ...options, headers });
    if (response.status === 401
            && !url.startsWith("/api/auth/login")
            && !url.startsWith("/api/auth/register")
            && !url.startsWith("/api/atm/")) {
        logout("Your session expired. Please sign in again.");
    }
    return response;
}

function escapeHtml(str) {
    if (str === null || str === undefined) return "";
    return String(str)
        .replace(/&/g, "&amp;")
        .replace(/</g, "&lt;")
        .replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;");
}

function formatInr(value) {
    return "₹" + Number(value || 0).toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

// --------------------------------------------------------
// Authentication Portal (Login / Register / Session)
// --------------------------------------------------------
function switchAuthMode(mode) {
    const loginForm = document.getElementById("login-form");
    const regForm = document.getElementById("register-form");
    const loginBtn = document.getElementById("auth-switch-login");
    const regBtn = document.getElementById("auth-switch-register");
    const errBanner = document.getElementById("auth-error-banner");

    errBanner.style.display = "none";
    if (mode === "register") {
        loginForm.style.display = "none";
        regForm.style.display = "block";
        loginBtn.classList.remove("active");
        regBtn.classList.add("active");
    } else {
        loginForm.style.display = "block";
        regForm.style.display = "none";
        loginBtn.classList.add("active");
        regBtn.classList.remove("active");
    }
}

function quickFillLogin(username, password) {
    switchAuthMode("login");
    document.getElementById("login-username").value = username;
    document.getElementById("login-password").value = password;
}

function showAuthError(msg) {
    const errBanner = document.getElementById("auth-error-banner");
    errBanner.textContent = msg;
    errBanner.style.display = "block";
}

async function handleLoginSubmit(event) {
    event.preventDefault();
    const btn = document.getElementById("btn-login-submit");
    const usernameOrEmail = document.getElementById("login-username").value.trim();
    const password = document.getElementById("login-password").value;

    btn.disabled = true;
    btn.textContent = "Authenticating...";
    document.getElementById("auth-error-banner").style.display = "none";

    try {
        const res = await fetch("/api/auth/login", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ usernameOrEmail, password })
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
            showAuthError(data.message || data.error || "Invalid username or password.");
            return;
        }
        localStorage.setItem(AUTH_STORAGE_KEY, data.token);
        await enterAuthenticatedWorkspace();
    } catch (err) {
        showAuthError("Network error while signing in: " + err.message);
    } finally {
        btn.disabled = false;
        btn.textContent = "🔐 Sign In to Banking Portal";
    }
}

async function handleRegisterSubmit(event) {
    event.preventDefault();
    const btn = document.getElementById("btn-register-submit");
    const payload = {
        firstName: document.getElementById("reg-first").value.trim(),
        lastName: document.getElementById("reg-last").value.trim(),
        username: document.getElementById("reg-username").value.trim(),
        email: document.getElementById("reg-email").value.trim(),
        phone: document.getElementById("reg-phone").value.trim(),
        initialDeposit: parseFloat(document.getElementById("reg-deposit").value || "0"),
        password: document.getElementById("reg-password").value
    };

    btn.disabled = true;
    btn.textContent = "Creating Account...";
    document.getElementById("auth-error-banner").style.display = "none";

    try {
        const res = await fetch("/api/auth/register", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(payload)
        });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) {
            showAuthError(data.message || data.error || "Registration failed. Check fields and retry.");
            return;
        }
        localStorage.setItem(AUTH_STORAGE_KEY, data.token);
        await enterAuthenticatedWorkspace();
    } catch (err) {
        showAuthError("Registration network error: " + err.message);
    } finally {
        btn.disabled = false;
        btn.textContent = "✨ Register & Provision Bank Account";
    }
}

async function restoreSession() {
    const token = getAuthToken();
    if (!token) {
        showAuthPortal();
        return;
    }
    try {
        const res = await apiFetch("/api/auth/me");
        if (!res.ok) {
            showAuthPortal();
            return;
        }
        currentUser = await res.json();
        activateWorkspaceUi();
    } catch {
        showAuthPortal();
    }
}

async function enterAuthenticatedWorkspace() {
    const res = await apiFetch("/api/auth/me");
    if (!res.ok) {
        showAuthError("Failed to fetch authenticated profile.");
        return;
    }
    currentUser = await res.json();
    activateWorkspaceUi();
}

function showAuthPortal(message = null) {
    document.getElementById("auth-portal").style.display = "block";
    document.getElementById("app-workspace").style.display = "none";
    document.getElementById("nav-user-pill").classList.add("hidden");
    document.getElementById("nav-refresh-btn").classList.add("hidden");
    document.getElementById("nav-logout-btn").classList.add("hidden");
    disconnectWebSocket();
    if (message) showAuthError(message);
}

function activateWorkspaceUi() {
    document.getElementById("auth-portal").style.display = "none";
    document.getElementById("app-workspace").style.display = "block";
    document.getElementById("nav-user-pill").classList.remove("hidden");
    document.getElementById("nav-refresh-btn").classList.remove("hidden");
    document.getElementById("nav-logout-btn").classList.remove("hidden");

    document.getElementById("nav-username").textContent = "@" + currentUser.username;
    const roleBadge = document.getElementById("nav-role-badge");
    roleBadge.textContent = currentUser.role;
    roleBadge.className = `tag ${currentUser.role === "ROLE_ADMIN" ? "tag-warning" : "tag-success"}`;

    // Role-based Admin elements visibility
    const isAdmin = currentUser.role === "ROLE_ADMIN";
    document.querySelectorAll(".admin-only").forEach(el => {
        el.classList.toggle("hidden-role", !isAdmin);
    });

    switchTab(isAdmin ? "tab-admin" : "tab-portal");
    loadAllData();
    connectWebSocket();
}

function logout(reason = null) {
    localStorage.removeItem(AUTH_STORAGE_KEY);
    currentUser = null;
    currentReports = [];
    showAuthPortal(reason);
}

// --------------------------------------------------------
// Navigation & Shared Helpers
// --------------------------------------------------------
function switchTab(tabId) {
    document.querySelectorAll(".tab-btn").forEach(btn => btn.classList.remove("active"));
    document.querySelectorAll(".tab-content").forEach(content => content.classList.remove("active"));

    const activeBtn = Array.from(document.querySelectorAll(".tab-btn")).find(btn =>
        btn.getAttribute("onclick")?.includes(tabId)
    );
    if (activeBtn) activeBtn.classList.add("active");

    const targetSection = document.getElementById(tabId);
    if (targetSection) targetSection.classList.add("active");

    if (tabId === "tab-portal") {
        loadPortalOverview();
    } else if (tabId === "tab-admin") {
        loadAdminDashboard();
    } else if (tabId === "tab-atm") {
        loadAtmWorkspace();
    } else if (tabId === "tab-history") {
        loadTransactionHistory();
    } else if (tabId === "tab-reports" && currentReports.length === 0) {
        loadAllReports();
    } else if (tabId === "tab-audit") {
        loadAuditAndFailedLogs();
    }
}

function generateRandomTxnId() {
    const randomHex = Math.random().toString(36).substring(2, 8).toUpperCase();
    const id = "TXN" + Date.now().toString().slice(-4) + randomHex;
    const mainInput = document.getElementById("txn-id");
    if (mainInput) mainInput.value = id;
    return id;
}

function loadAllData() {
    loadAccounts();
    loadPortalOverview();
    loadAtmWorkspace();
    loadTransactionHistory();
    loadAuditAndFailedLogs();
    if (currentUser?.role === "ROLE_ADMIN") {
        loadAdminDashboard();
    }
}

// --------------------------------------------------------
// User Portal Overview, Live Balance & 2FA Controls
// --------------------------------------------------------
async function loadPortalOverview() {
    if (!currentUser) return;
    try {
        const [profileRes, myAccRes] = await Promise.all([
            apiFetch("/api/auth/me"),
            apiFetch("/api/accounts/my")
        ]);
        if (profileRes.ok) {
            currentUser = await profileRes.json();
        }
        if (myAccRes.ok) {
            myAccounts = await myAccRes.json();
        }

        const totalBalance = myAccounts.reduce((sum, acc) => sum + Number(acc.balance || 0), 0);
        document.getElementById("portal-fullname").textContent = currentUser.fullName || currentUser.username;
        document.getElementById("portal-primary-accno").textContent =
            myAccounts.length > 0 ? `${myAccounts[0].accountId} • ${myAccounts[0].accountNumber}` : "System Admin";
        document.getElementById("portal-live-balance").textContent = formatInr(totalBalance);

        const twoFaBadge = document.getElementById("portal-2fa-badge");
        const twoFaPill = document.getElementById("twofa-status-pill");
        if (currentUser.twoFactorEnabled) {
            twoFaBadge.textContent = "2FA: ENABLED";
            twoFaBadge.className = "tag tag-success";
            twoFaPill.textContent = "ACTIVE";
            twoFaPill.className = "tag tag-success";
        } else {
            twoFaBadge.textContent = "2FA: OFF";
            twoFaBadge.className = "tag tag-warning";
            twoFaPill.textContent = "INACTIVE";
            twoFaPill.className = "tag tag-warning";
        }

        renderMyAccounts();
    } catch (err) {
        console.error("Failed loading portal overview:", err);
    }
}

function renderMyAccounts() {
    const container = document.getElementById("my-accounts-list");
    container.innerHTML = "";

    if (myAccounts.length === 0) {
        container.innerHTML = `<p style="color:var(--text-muted); font-size:0.9rem;">No accounts found.</p>`;
        return;
    }

    myAccounts.forEach(acc => {
        const isFrozen = acc.status !== "ACTIVE";
        const card = document.createElement("div");
        card.className = `account-card ${isFrozen ? "frozen" : ""}`;
        card.style.marginBottom = "0.75rem";
        card.innerHTML = `
            <div class="acc-header">
                <div>
                    <div class="acc-id">${escapeHtml(acc.accountId)}</div>
                    <div class="acc-num">${escapeHtml(acc.accountNumber)}</div>
                </div>
                <span class="tag ${isFrozen ? "tag-warning" : "tag-success"}">${escapeHtml(acc.status)}</span>
            </div>
            <div class="acc-balance">${formatInr(acc.balance)}</div>
            <div class="acc-meta">
                <span style="color:var(--text-muted)">${escapeHtml(acc.customerName)} (${escapeHtml(acc.currency)})</span>
                <button class="btn btn-secondary" style="padding:0.25rem 0.6rem; font-size:0.75rem;"
                        onclick="openQuickTxnModal('TRANSFER', '${escapeHtml(acc.accountId)}')">Transfer ➔</button>
            </div>
        `;
        container.appendChild(card);
    });
}

async function generateUser2faSecret() {
    if (!currentUser) return;
    try {
        const res = await apiFetch(`/api/auth/2fa/generate?username=${encodeURIComponent(currentUser.username)}`, {
            method: "POST"
        });
        const data = await res.json();
        if (res.ok) {
            document.getElementById("twofa-setup-box").style.display = "block";
            document.getElementById("twofa-secret-text").textContent = data.secret;
            document.getElementById("twofa-uri-text").textContent = data.otpAuthUrl;
            document.getElementById("twofa-feedback").textContent = "";
        }
    } catch (err) {
        console.error("2FA generation error:", err);
    }
}

async function enableUser2fa() {
    if (!currentUser) return;
    const code = document.getElementById("twofa-code-input").value.trim();
    const feedback = document.getElementById("twofa-feedback");
    if (!code) {
        feedback.style.color = "#b91c1c";
        feedback.textContent = "Enter the 6-digit OTP code from your authenticator app.";
        return;
    }

    try {
        const res = await apiFetch(
            `/api/auth/2fa/enable?username=${encodeURIComponent(currentUser.username)}&code=${encodeURIComponent(code)}`,
            { method: "POST" }
        );
        const data = await res.json();
        feedback.style.color = data.twoFactorEnabled ? "#15803d" : "#b91c1c";
        feedback.textContent = data.message;
        if (data.twoFactorEnabled) {
            await loadPortalOverview();
        }
    } catch (err) {
        feedback.style.color = "#b91c1c";
        feedback.textContent = "Error enabling 2FA: " + err.message;
    }
}

// --------------------------------------------------------
// Quick Deposit / Withdraw / Transfer Modal (Day 12)
// --------------------------------------------------------
function openQuickTxnModal(type, prefillAccountId = null) {
    const modal = document.getElementById("quick-txn-modal");
    document.getElementById("modal-txn-type").value = type;
    document.getElementById("modal-txn-id").value = generateRandomTxnId();
    document.getElementById("modal-txn-amount").value = "";
    document.getElementById("modal-txn-feedback").style.display = "none";

    const titles = {
        DEPOSIT: "➕ Quick Deposit",
        WITHDRAWAL: "➖ Quick Withdrawal",
        TRANSFER: "💸 Transfer Funds"
    };
    document.getElementById("modal-txn-title").textContent = titles[type] || "Execute Transaction";

    const srcGroup = document.getElementById("modal-group-source");
    const destGroup = document.getElementById("modal-group-dest");
    srcGroup.style.display = type === "DEPOSIT" ? "none" : "block";
    destGroup.style.display = type === "WITHDRAWAL" ? "none" : "block";

    const srcSelect = document.getElementById("modal-txn-source");
    const destSelect = document.getElementById("modal-txn-dest");
    srcSelect.innerHTML = "";
    destSelect.innerHTML = "";

    const ownedSourceList = myAccounts.length > 0 ? myAccounts : allAccounts;
    ownedSourceList.forEach(acc => {
        srcSelect.add(new Option(`${acc.accountId} (${formatInr(acc.balance)})`, acc.accountId));
    });
    allAccounts.forEach(acc => {
        destSelect.add(new Option(`${acc.accountId} - ${acc.customerName} (${formatInr(acc.balance)})`, acc.accountId));
    });

    if (prefillAccountId) {
        srcSelect.value = prefillAccountId;
    }
    if (type === "DEPOSIT" && myAccounts.length > 0) {
        destSelect.value = myAccounts[0].accountId;
    } else if (type === "TRANSFER" && destSelect.options.length > 1 && destSelect.value === srcSelect.value) {
        const alt = Array.from(destSelect.options).find(o => o.value !== srcSelect.value);
        if (alt) destSelect.value = alt.value;
    }

    modal.classList.remove("hidden");
}

function closeQuickTxnModal() {
    document.getElementById("quick-txn-modal").classList.add("hidden");
}

async function handleModalTransactionSubmit(event) {
    event.preventDefault();
    const type = document.getElementById("modal-txn-type").value;
    const txnId = document.getElementById("modal-txn-id").value.trim();
    const amount = parseFloat(document.getElementById("modal-txn-amount").value);
    const src = type !== "DEPOSIT" ? document.getElementById("modal-txn-source").value : null;
    const dest = type !== "WITHDRAWAL" ? document.getElementById("modal-txn-dest").value : null;

    const feedback = document.getElementById("modal-txn-feedback");
    const btn = document.getElementById("modal-txn-submit-btn");
    btn.disabled = true;

    try {
        const res = await apiFetch("/api/transactions", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({
                transactionId: txnId,
                sourceAccount: src,
                destinationAccount: dest,
                amount: amount,
                type: type
            })
        });
        const data = await res.json();
        feedback.style.display = "block";
        if (res.ok) {
            feedback.style.background = "#dcfce7";
            feedback.style.color = "#15803d";
            feedback.innerHTML = `✅ <strong>Success!</strong> Txn <code>${escapeHtml(data.transactionId)}</code> settled in ${data.durationMs}ms.`;
            await loadAllData();
            setTimeout(closeQuickTxnModal, 900);
        } else {
            feedback.style.background = "#fee2e2";
            feedback.style.color = "#991b1b";
            feedback.innerHTML = `❌ <strong>${escapeHtml(data.errorCode || "ERROR")}:</strong> ${escapeHtml(data.message)}`;
            await loadTransactionHistory();
        }
    } catch (err) {
        feedback.style.display = "block";
        feedback.style.background = "#fee2e2";
        feedback.style.color = "#991b1b";
        feedback.textContent = "Request failed: " + err.message;
    } finally {
        btn.disabled = false;
    }
}

// --------------------------------------------------------
// 1. Accounts Directory API
// --------------------------------------------------------
async function loadAccounts() {
    try {
        const res = await apiFetch("/api/accounts");
        if (!res.ok) return;
        allAccounts = await res.json();

        const grid = document.getElementById("accounts-grid");
        grid.innerHTML = "";

        const srcSelect = document.getElementById("txn-source");
        const destSelect = document.getElementById("txn-dest");
        const prevSrc = srcSelect.value;
        const prevDest = destSelect.value;
        srcSelect.innerHTML = "";
        destSelect.innerHTML = "";

        allAccounts.forEach(acc => {
            const isFrozen = acc.status !== "ACTIVE";
            const card = document.createElement("div");
            card.className = `account-card ${isFrozen ? "frozen" : ""}`;
            card.innerHTML = `
                <div class="acc-header">
                    <div>
                        <div class="acc-id">${escapeHtml(acc.accountId)}</div>
                        <div class="acc-num">${escapeHtml(acc.accountNumber)}</div>
                    </div>
                    <span class="tag ${isFrozen ? "tag-warning" : "tag-success"}">${escapeHtml(acc.status)}</span>
                </div>
                <div class="acc-customer">👤 ${escapeHtml(acc.customerName)}</div>
                <div class="acc-balance">${formatInr(acc.balance)}</div>
                <div class="acc-meta">
                    <span style="color: var(--text-muted)">Currency: ${escapeHtml(acc.currency)}</span>
                    <button class="btn btn-secondary" style="padding: 0.2rem 0.5rem; font-size: 0.75rem;" onclick="prefillTxn('${escapeHtml(acc.accountId)}')">Select</button>
                </div>
            `;
            grid.appendChild(card);

            const opt1 = new Option(`${acc.accountId} (${acc.customerName} - ${formatInr(acc.balance)})`, acc.accountId);
            const opt2 = new Option(`${acc.accountId} (${acc.customerName} - ${formatInr(acc.balance)})`, acc.accountId);
            srcSelect.add(opt1);
            destSelect.add(opt2);
        });

        if (prevSrc && Array.from(srcSelect.options).some(o => o.value === prevSrc)) {
            srcSelect.value = prevSrc;
        }
        if (prevDest && Array.from(destSelect.options).some(o => o.value === prevDest)) {
            destSelect.value = prevDest;
        } else if (destSelect.options.length > 1) {
            destSelect.selectedIndex = 1;
        }
    } catch (err) {
        console.error("Error loading accounts:", err);
    }
}

function prefillTxn(accId) {
    switchTab("tab-execute");
    document.getElementById("txn-source").value = accId;
}

async function resetAcc1001() {
    try {
        const res = await apiFetch("/api/accounts/ACC1001/reset-10k", { method: "POST" });
        if (res.ok) {
            await loadAllData();
            alert("Account ACC1001 balance has been successfully reset to ₹10,000.00 for testing!");
        }
    } catch (err) {
        alert("Failed to reset balance: " + err);
    }
}

function toggleAccountInputs() {
    const type = document.getElementById("txn-type").value;
    const groupSrc = document.getElementById("group-source-acc");
    const groupDest = document.getElementById("group-dest-acc");

    if (type === "DEPOSIT") {
        groupSrc.style.display = "none";
        groupDest.style.display = "block";
    } else if (type === "WITHDRAWAL") {
        groupSrc.style.display = "block";
        groupDest.style.display = "none";
    } else {
        groupSrc.style.display = "block";
        groupDest.style.display = "block";
    }
}

// --------------------------------------------------------
// 2. Transaction Submit Studio
// --------------------------------------------------------
async function handleTransactionSubmit(event) {
    event.preventDefault();

    const type = document.getElementById("txn-type").value;
    const txnId = document.getElementById("txn-id").value.trim();
    const amount = parseFloat(document.getElementById("txn-amount").value);
    const srcAcc = type !== "DEPOSIT" ? document.getElementById("txn-source").value : null;
    const destAcc = type !== "WITHDRAWAL" ? document.getElementById("txn-dest").value : null;

    const payload = {
        transactionId: txnId,
        sourceAccount: srcAcc,
        destinationAccount: destAcc,
        amount: amount,
        type: type
    };

    const banner = document.getElementById("txn-result-banner");
    const jsonOutput = document.getElementById("txn-response-json");

    try {
        const res = await apiFetch("/api/transactions", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(payload)
        });

        const data = await res.json();
        jsonOutput.textContent = JSON.stringify(data, null, 2);

        if (res.ok) {
            banner.style.display = "block";
            banner.style.background = "#dcfce7";
            banner.style.border = "1px solid #86efac";
            banner.style.color = "#15803d";
            banner.innerHTML = `<strong>✅ Transaction Succeeded!</strong><br>
                                Thread: <code>${escapeHtml(data.threadName)}</code> | Duration: ${data.durationMs}ms<br>
                                Remaining Source Balance: ${data.remainingSourceBalance !== null ? formatInr(data.remainingSourceBalance) : "N/A"}`;
            generateRandomTxnId();
            loadAllData();
        } else {
            banner.style.display = "block";
            banner.style.background = "#fee2e2";
            banner.style.border = "1px solid #fca5a5";
            banner.style.color = "#991b1b";
            banner.innerHTML = `<strong>❌ Transaction Rejected / Failed!</strong><br>
                                Code: <code>${escapeHtml(data.errorCode)}</code> | Category: ${escapeHtml(data.errorCategory)}<br>
                                Reason: ${escapeHtml(data.message)}`;
            loadTransactionHistory();
            loadAuditAndFailedLogs();
        }
    } catch (err) {
        banner.style.display = "block";
        banner.style.background = "#fee2e2";
        banner.style.color = "#991b1b";
        banner.innerHTML = `<strong>Network / System Error:</strong> ${escapeHtml(err.message)}`;
    }
}

// --------------------------------------------------------
// 2B. Transaction History Ledger with Status Badges
// --------------------------------------------------------
async function loadTransactionHistory() {
    try {
        const res = await apiFetch("/api/transactions/history?limit=60");
        if (!res.ok) return;
        cachedHistory = await res.json();
        renderHistoryTables();
    } catch (err) {
        console.error("Failed loading transaction history:", err);
    }
}

function filterTransactionHistory(status) {
    historyFilter = status;
    renderHistoryTables();
}

function renderHistoryTables() {
    const portalTbody = document.querySelector("#portal-recent-history-table tbody");
    const fullTbody = document.querySelector("#full-history-table tbody");

    if (portalTbody) {
        portalTbody.innerHTML = "";
        cachedHistory.slice(0, 8).forEach(item => {
            const route = `${item.sourceAccount || "EXTERNAL"} ➔ ${item.destinationAccount || "CASH/EXTERNAL"}`;
            const ch = item.channel || "INTERNET_BANKING";
            const chLabel = ch === "ATM" ? "🏧 ATM" : (ch === "CORE" ? "⚙️ CORE" : "🌐 WEB");
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><code>${escapeHtml(item.transactionId)}</code></td>
                <td><span class="channel-badge channel-${escapeHtml(ch)}">${chLabel}</span></td>
                <td>${escapeHtml(item.operationType)}</td>
                <td><small>${escapeHtml(route)}</small></td>
                <td><strong>${item.amount !== null ? formatInr(item.amount) : "—"}</strong></td>
                <td><span class="status-badge status-${escapeHtml(item.status)}">${escapeHtml(item.status)}</span></td>
                <td style="font-size:0.82rem; color:#475569;">${escapeHtml(item.details)}</td>
                <td style="font-size:0.78rem; color:#64748b;">${item.timestamp ? new Date(item.timestamp).toLocaleString() : ""}</td>
            `;
            portalTbody.appendChild(tr);
        });
    }

    if (fullTbody) {
        fullTbody.innerHTML = "";
        const rows = historyFilter === "ALL"
            ? cachedHistory
            : cachedHistory.filter(i => i.status === historyFilter);
        rows.forEach(item => {
            const ch = item.channel || "INTERNET_BANKING";
            const chLabel = ch === "ATM" ? "🏧 ATM" : (ch === "CORE" ? "⚙️ CORE" : "🌐 WEB");
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><code>${escapeHtml(item.transactionId)}</code></td>
                <td><span class="channel-badge channel-${escapeHtml(ch)}">${chLabel}</span></td>
                <td>${escapeHtml(item.operationType)}</td>
                <td>${escapeHtml(item.sourceAccount || "—")}</td>
                <td>${escapeHtml(item.destinationAccount || "—")}</td>
                <td><strong>${item.amount !== null ? formatInr(item.amount) : "—"}</strong></td>
                <td><span class="status-badge status-${escapeHtml(item.status)}">${escapeHtml(item.status)}</span></td>
                <td style="font-size:0.84rem;">${escapeHtml(item.details)}</td>
                <td style="font-size:0.78rem; color:#64748b;">${item.timestamp ? new Date(item.timestamp).toLocaleString() : ""}</td>
            `;
            fullTbody.appendChild(tr);
        });
    }
}

// --------------------------------------------------------
// 3. Mandatory Concurrency Scenario
// --------------------------------------------------------
async function runConcurrencyScenario() {
    const btn = document.getElementById("btn-run-concurrency");
    const resultsContainer = document.getElementById("concurrency-results");
    const verdict = document.getElementById("concurrency-verdict");
    const cardsContainer = document.getElementById("thread-cards-container");

    btn.disabled = true;
    btn.textContent = "⏳ Running simultaneous threads with CountDownLatch...";

    try {
        const res = await apiFetch("/api/concurrency/run-mandatory-scenario", { method: "POST" });
        const data = await res.json();

        resultsContainer.style.display = "block";
        cardsContainer.innerHTML = "";

        if (data.invariantSatisfied) {
            verdict.style.background = "#dcfce7";
            verdict.style.color = "#166534";
            verdict.style.border = "1px solid #86efac";
            verdict.innerHTML = `🏆 <strong>INVARIANT SATISFIED:</strong> ${escapeHtml(data.summary)}<br>
                                 Opening: ${formatInr(data.openingBalance)} ➔ Final Balance: ${formatInr(data.finalBalance)}`;
        } else {
            verdict.style.background = "#fee2e2";
            verdict.style.color = "#991b1b";
            verdict.innerHTML = `❌ <strong>INVARIANT VIOLATION:</strong> ${escapeHtml(data.summary)}`;
        }

        data.threadDetails.forEach(thread => {
            const isWinner = thread.status === "SUCCESS";
            const card = document.createElement("div");
            card.className = `thread-card ${isWinner ? "winner" : "loser"}`;
            card.innerHTML = `
                <div style="display:flex; justify-content:space-between; align-items:center; margin-bottom:0.5rem;">
                    <strong>${isWinner ? "✅ WINNING THREAD" : "⛔ REJECTED THREAD"}</strong>
                    <span class="tag ${isWinner ? "tag-success" : "tag-danger"}">${escapeHtml(thread.status)}</span>
                </div>
                <div><strong>Thread Name:</strong> <code>${escapeHtml(thread.threadName)}</code></div>
                <div><strong>Txn ID:</strong> <code>${escapeHtml(thread.transactionId)}</code></div>
                <div><strong>Requested Amount:</strong> ${formatInr(thread.requestedAmount)}</div>
                <div><strong>Duration:</strong> ${thread.durationMs} ms</div>
                <div style="margin-top:0.5rem; font-size:0.85rem; color:#334155;"><strong>Outcome Detail:</strong> ${escapeHtml(thread.message)}</div>
            `;
            cardsContainer.appendChild(card);
        });

        loadAllData();
    } catch (err) {
        alert("Failed to execute concurrency test: " + err);
    } finally {
        btn.disabled = false;
        btn.textContent = "⚡ Fire Simultaneous Concurrency Test Now";
    }
}

async function runBidirectionalProbe() {
    const btn = document.getElementById("btn-run-probe");
    const box = document.getElementById("probe-results-box");
    btn.disabled = true;
    btn.textContent = "⏳ Dispatching 20 simultaneous opposing transfers...";

    try {
        const res = await apiFetch("/api/concurrency/run-bidirectional-probe?pairs=10", { method: "POST" });
        const data = await res.json();
        box.style.display = "block";
        box.innerHTML = `
            <div style="font-weight: 700; color: ${data.deadlocksDetected === 0 && data.balanceConserved ? "#15803d" : "#b91c1c"}; margin-bottom: 0.4rem;">
                ${escapeHtml(data.summary)}
            </div>
            <div style="font-size: 0.85rem; color: #4a3728;">
                <strong>Pair:</strong> <code>${escapeHtml(data.accountPair)}</code> |
                <strong>Total Transfers:</strong> ${data.totalTransfers} |
                <strong>Succeeded:</strong> ${data.successfulTransfers} |
                <strong>Deadlocks:</strong> ${data.deadlocksDetected} |
                <strong>Duration:</strong> ${data.durationMs}ms |
                <strong>Balance Conserved:</strong> ${formatInr(data.combinedBalanceBefore)} ➔ ${formatInr(data.combinedBalanceAfter)}
            </div>
        `;
        loadAllData();
    } catch (err) {
        alert("Bidirectional probe failed: " + err);
    } finally {
        btn.disabled = false;
        btn.textContent = "🔄 Run 20-Transfer Bidirectional Deadlock Probe";
    }
}

// --------------------------------------------------------
// 3B. Admin Dashboard, Account Governance & Live Audit Stream (Day 13)
// --------------------------------------------------------
async function loadAdminDashboard() {
    if (!currentUser || currentUser.role !== "ROLE_ADMIN") return;
    try {
        const [summaryRes, streamRes, aiRes, accRes, atmCardsRes, atmTermsRes] = await Promise.all([
            apiFetch("/api/admin/system-summary"),
            apiFetch("/api/admin/audit-stream?limit=25"),
            apiFetch("/api/admin/ai-insights"),
            apiFetch("/api/accounts"),
            apiFetch("/api/admin/atm/cards"),
            apiFetch("/api/atm/terminals")
        ]);

        if (summaryRes.ok) {
            const s = await summaryRes.json();
            document.getElementById("kpi-liquidity").textContent = formatInr(s.totalSystemLiquidity);
            document.getElementById("kpi-accounts-sub").textContent =
                `${s.totalAccounts} Accounts (${s.activeAccounts} Active / ${s.frozenAccounts} Frozen)`;
            document.getElementById("kpi-volume").textContent = formatInr(s.totalVolumeProcessed);
            document.getElementById("kpi-txns-sub").textContent =
                `${s.totalTransactions} Txns • ${s.successRatePercent}% Success Rate`;
            document.getElementById("kpi-users").textContent = s.totalUsers;
            document.getElementById("kpi-customers-sub").textContent =
                `${s.totalCustomers} Customer Profiles • Status: ${s.systemStatus}`;
            document.getElementById("kpi-audits").textContent = s.totalAuditRecords;
            document.getElementById("kpi-failures-sub").textContent =
                `${s.totalFailedTransactions} Failed • ${s.avgDurationMs}ms Avg Latency`;
        }

        if (accRes.ok) {
            const accounts = await accRes.json();
            const govTbody = document.querySelector("#admin-governance-table tbody");
            govTbody.innerHTML = "";
            accounts.forEach(acc => {
                const isActive = acc.status === "ACTIVE";
                const isFrozen = acc.status === "FROZEN";
                const actionBtn = isActive
                    ? `<button class="btn btn-danger" style="padding:0.25rem 0.6rem; font-size:0.75rem;" onclick="toggleAccountFreeze('${escapeHtml(acc.accountId)}', true)">Freeze</button>`
                    : isFrozen
                        ? `<button class="btn btn-success" style="padding:0.25rem 0.6rem; font-size:0.75rem;" onclick="toggleAccountFreeze('${escapeHtml(acc.accountId)}', false)">Activate</button>`
                        : `<span style="color:var(--text-muted); font-size:0.75rem;">CLOSED</span>`;
                const tr = document.createElement("tr");
                tr.innerHTML = `
                    <td><code>${escapeHtml(acc.accountId)}</code></td>
                    <td>${escapeHtml(acc.customerName)}</td>
                    <td><strong>${formatInr(acc.balance)}</strong></td>
                    <td><span class="tag ${isActive ? "tag-success" : "tag-warning"}">${escapeHtml(acc.status)}</span></td>
                    <td>${actionBtn}</td>
                `;
                govTbody.appendChild(tr);
            });
        }

        if (aiRes.ok) {
            const ai = await aiRes.json();
            document.getElementById("admin-ai-rating").textContent = ai.overallHealthRating || "OPTIMAL";
            const insightsList = document.getElementById("admin-ai-insights-list");
            const items = (ai.diagnoses || []).slice(0, 3).map(d => `
                <div style="padding: 0.5rem 0; border-bottom: 1px solid var(--border);">
                    <strong>${escapeHtml(d.queryTitle)}</strong>
                    <span class="tag tag-success" style="margin-left:0.4rem;">${escapeHtml(d.scanTypeDetected)}</span><br>
                    <small style="color:var(--text-muted);">${escapeHtml(d.recommendedAction)}</small>
                </div>
            `).join("");
            insightsList.innerHTML = items || "<p>No active advisories.</p>";
        }

        if (streamRes.ok) {
            const stream = await streamRes.json();
            const chips = document.getElementById("admin-failure-chips");
            const breakdown = stream.failureBreakdown || {};
            chips.innerHTML = Object.entries(breakdown).map(([cat, cnt]) =>
                `<span class="tag tag-danger">${escapeHtml(cat)}: ${cnt}</span>`
            ).join("") || `<span class="tag tag-success">0 Failure Categories</span>`;

            const liveAuditTbody = document.querySelector("#admin-live-audit-table tbody");
            liveAuditTbody.innerHTML = "";
            (stream.audits || []).forEach(a => {
                const tr = document.createElement("tr");
                tr.innerHTML = `
                    <td><code>${escapeHtml(a.transactionId)}</code></td>
                    <td>${escapeHtml(a.operationType)}</td>
                    <td><code>${escapeHtml(a.threadName)}</code></td>
                    <td>${a.durationMs}ms</td>
                    <td><span class="tag ${a.status === "SUCCESS" ? "tag-success" : "tag-danger"}">${escapeHtml(a.status)}</span></td>
                    <td style="font-size:0.78rem; color:var(--text-muted);">${a.recordedAt ? new Date(a.recordedAt).toLocaleString() : ""}</td>
                `;
                liveAuditTbody.appendChild(tr);
            });
        }

        if (atmCardsRes.ok) {
            const cards = await atmCardsRes.json();
            const cardsTbody = document.querySelector("#admin-atm-cards-table tbody");
            if (cardsTbody) {
                cardsTbody.innerHTML = "";
                cards.forEach(c => {
                    const blocked = c.status !== "ACTIVE";
                    const tr = document.createElement("tr");
                    tr.innerHTML = `
                        <td><code>${escapeHtml(c.maskedCardNumber)}</code><br><small style="color:var(--text-muted)">${escapeHtml(c.cardId)} (fails: ${c.failedPinAttempts})</small></td>
                        <td><code>${escapeHtml(c.accountId)}</code></td>
                        <td>${formatInr(c.remainingDailyLimit)} / ${formatInr(c.dailyLimit)}</td>
                        <td><span class="tag ${blocked ? "tag-danger" : "tag-success"}">${escapeHtml(c.status)}</span></td>
                        <td>${blocked
                            ? `<button class="btn btn-success" style="padding:0.25rem 0.6rem; font-size:0.75rem;" onclick="adminUnblockAtmCard('${escapeHtml(c.cardId)}')">Unblock</button>`
                            : `<span style="color:var(--text-muted); font-size:0.75rem;">Healthy</span>`}</td>
                    `;
                    cardsTbody.appendChild(tr);
                });
            }
        }

        if (atmTermsRes.ok) {
            const terms = await atmTermsRes.json();
            const termsTbody = document.querySelector("#admin-atm-terminals-table tbody");
            if (termsTbody) {
                termsTbody.innerHTML = "";
                terms.forEach(t => {
                    const tr = document.createElement("tr");
                    tr.innerHTML = `
                        <td><code>${escapeHtml(t.terminalId)}</code></td>
                        <td style="font-size:0.82rem;">${escapeHtml(t.location)}</td>
                        <td><strong>${formatInr(t.cashAvailable)}</strong></td>
                        <td><span class="tag ${t.status === "ONLINE" ? "tag-success" : "tag-danger"}">${escapeHtml(t.status)}</span></td>
                        <td><button class="btn btn-secondary" style="padding:0.25rem 0.6rem; font-size:0.75rem;" onclick="adminRefillAtmTerminal('${escapeHtml(t.terminalId)}')">+ ₹1,00,000</button></td>
                    `;
                    termsTbody.appendChild(tr);
                });
            }
        }
    } catch (err) {
        console.error("Failed loading Admin dashboard:", err);
    }
}

async function toggleAccountFreeze(accountId, shouldFreeze) {
    try {
        const endpoint = shouldFreeze
            ? `/api/admin/accounts/${encodeURIComponent(accountId)}/freeze`
            : `/api/admin/accounts/${encodeURIComponent(accountId)}/unfreeze`;
        const res = await apiFetch(endpoint, { method: "POST" });
        if (res.ok) {
            await loadAllData();
        }
    } catch (err) {
        alert("Failed updating account governance state: " + err);
    }
}

// --------------------------------------------------------
// 4. Benchmark Suite
// --------------------------------------------------------
async function runBenchmarkSuite() {
    const count = document.getElementById("bm-txn-count").value;
    const btn = document.getElementById("btn-run-bm");
    const spinner = document.getElementById("bm-spinner");
    const container = document.getElementById("benchmark-results-container");
    const tbody = document.querySelector("#benchmark-table tbody");
    const analysisText = document.getElementById("bm-analysis-text");

    btn.disabled = true;
    spinner.style.display = "inline";

    try {
        const res = await apiFetch(`/api/benchmark/run?transactions=${count}`, { method: "POST" });
        const data = await res.json();

        container.style.display = "block";
        tbody.innerHTML = "";

        data.threadMetrics.forEach(metric => {
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><strong>${metric.workerThreads} Threads</strong></td>
                <td>${metric.totalTransactions.toLocaleString()}</td>
                <td style="color:#15803d; font-weight:600;">${metric.successfulTransactions.toLocaleString()}</td>
                <td style="color:#b91c1c; font-weight:600;">${metric.failedTransactions.toLocaleString()}</td>
                <td>${metric.totalTimeMs.toLocaleString()} ms</td>
                <td><strong style="color:var(--accent); font-size:1.05rem;">${metric.tps} TPS</strong></td>
                <td style="font-size:0.85rem; color:#475569;">${escapeHtml(metric.observedBottleneck)}</td>
            `;
            tbody.appendChild(tr);
        });

        analysisText.textContent = data.bottleneckAnalysis;
        loadAllData();
    } catch (err) {
        alert("Benchmark execution error: " + err);
    } finally {
        btn.disabled = false;
        spinner.style.display = "none";
    }
}

// --------------------------------------------------------
// 5. SQL Reports
// --------------------------------------------------------
async function loadAllReports() {
    try {
        const res = await apiFetch("/api/reports");
        if (!res.ok) return;
        currentReports = await res.json();
        if (currentReports.length > 0) {
            showReport(1);
        }
    } catch (err) {
        console.error("Error loading reports:", err);
    }
}

function showReport(reportId) {
    const report = currentReports.find(r => r.reportId === reportId);
    if (!report) return;

    document.getElementById("report-title").textContent = report.reportTitle;
    document.getElementById("report-sql").textContent = report.sqlQuery;
    document.getElementById("report-explain").textContent = report.explainPlan;

    const thead = document.getElementById("report-thead");
    const tbody = document.getElementById("report-tbody");
    thead.innerHTML = "";
    tbody.innerHTML = "";

    const headerRow = document.createElement("tr");
    report.columns.forEach(col => {
        const th = document.createElement("th");
        th.textContent = col.toUpperCase().replace(/_/g, " ");
        headerRow.appendChild(th);
    });
    thead.appendChild(headerRow);

    report.rows.forEach(row => {
        const tr = document.createElement("tr");
        report.columns.forEach(col => {
            const td = document.createElement("td");
            td.textContent = row[col] !== null ? row[col] : "NULL";
            tr.appendChild(td);
        });
        tbody.appendChild(tr);
    });
}

// --------------------------------------------------------
// 6. Audit & Failure Logs
// --------------------------------------------------------
async function loadAuditAndFailedLogs() {
    try {
        const [auditRes, failedRes] = await Promise.all([
            apiFetch("/api/transactions/audit?limit=25"),
            apiFetch("/api/transactions/failed?limit=25")
        ]);
        if (!auditRes.ok || !failedRes.ok) return;

        const audits = await auditRes.json();
        const fails = await failedRes.json();

        const auditTbody = document.querySelector("#audit-table tbody");
        auditTbody.innerHTML = "";
        audits.forEach(a => {
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><code>${escapeHtml(a.transactionId)}</code></td>
                <td>${escapeHtml(a.operationType)}</td>
                <td><code>${escapeHtml(a.threadName)}</code></td>
                <td>${a.durationMs}ms</td>
                <td><span class="tag ${a.status === "SUCCESS" ? "tag-success" : "tag-danger"}">${escapeHtml(a.status)}</span></td>
            `;
            auditTbody.appendChild(tr);
        });

        const failedTbody = document.querySelector("#failed-table tbody");
        failedTbody.innerHTML = "";
        fails.forEach(f => {
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><code>${escapeHtml(f.transactionId)}</code></td>
                <td><span class="tag tag-danger">${escapeHtml(f.errorCategory)}</span></td>
                <td><code>${escapeHtml(f.errorCode)}</code></td>
                <td style="font-size:0.85rem;">${escapeHtml(f.failureReason)}</td>
            `;
            failedTbody.appendChild(tr);
        });
    } catch (err) {
        console.error("Error loading logs:", err);
    }
}

// --------------------------------------------------------
// 7. AI Banking Assistant Chatbot
// --------------------------------------------------------
function toggleChatWindow() {
    const win = document.getElementById("chatbot-window");
    win.classList.toggle("hidden");
    if (!win.classList.contains("hidden")) {
        document.getElementById("chat-input").focus();
    }
}

function sendQuickChat(text) {
    document.getElementById("chat-input").value = text;
    sendChatMessage();
}

async function sendChatMessage() {
    const input = document.getElementById("chat-input");
    const text = input.value.trim();
    if (!text) return;

    appendChatMessage("user", text);
    input.value = "";

    try {
        const res = await apiFetch("/api/chatbot/query", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ query: text })
        });
        const data = await res.json();
        appendChatMessage("bot", data.answer || "Please sign in to query live banking data.", data.suggestedQuestions);
    } catch (err) {
        appendChatMessage("bot", "Sorry, I encountered an issue connecting to the core engine: " + err.message);
    }
}

function appendChatMessage(sender, text, suggestions = []) {
    const messages = document.getElementById("chat-messages");
    const div = document.createElement("div");
    div.className = `chat-msg ${sender}`;

    let formatted = escapeHtml(text)
        .replace(/\*\*(.*?)\*\*/g, "<strong>$1</strong>")
        .replace(/`(.*?)`/g, "<code>$1</code>")
        .replace(/\n/g, "<br>");

    div.innerHTML = formatted;

    if (suggestions && suggestions.length > 0) {
        const suggContainer = document.createElement("div");
        suggContainer.className = "chat-suggestions";
        suggestions.forEach(q => {
            const btn = document.createElement("button");
            btn.className = "suggestion-pill";
            btn.textContent = q;
            btn.onclick = () => sendQuickChat(q);
            suggContainer.appendChild(btn);
        });
        div.appendChild(suggContainer);
    }

    messages.appendChild(div);
    messages.scrollTop = messages.scrollHeight;
}

// --------------------------------------------------------
// 8. AI Innovations Lab Handlers
// --------------------------------------------------------
async function runAiFraudAssessment() {
    const acc = document.getElementById("ai-fraud-acc").value.trim();
    const amount = parseFloat(document.getElementById("ai-fraud-amount").value);
    const type = document.getElementById("ai-fraud-type").value;
    const scoreDisplay = document.getElementById("ai-fraud-score-display");
    const factorsDisplay = document.getElementById("ai-fraud-factors");

    const payload = {
        transactionId: "TXN-FRAUD-TEST-" + Date.now().toString().slice(-4),
        sourceAccount: acc,
        destinationAccount: null,
        amount: amount,
        type: type
    };

    try {
        const res = await apiFetch("/api/ai/fraud/assess", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify(payload)
        });
        const data = await res.json();

        scoreDisplay.innerHTML = `Risk Score: <strong style="color: ${data.fraudFlagged ? "#ef4444" : (data.riskScore >= 0.5 ? "#f59e0b" : "#10b981")}">${data.riskScore} / 1.00</strong> [${escapeHtml(data.riskLevel)}]`;

        let factorsHtml = `<strong>Status:</strong> ${data.fraudFlagged ? "⛔ FLAGGED AS FRAUD (Transaction Intercepted)" : "✅ APPROVED (Low Risk)"}<br><br><strong>Detected Factors:</strong><ul style="margin-left:1.2rem; margin-top:0.3rem;">`;
        data.riskFactors.forEach(f => {
            factorsHtml += `<li>${escapeHtml(f)}</li>`;
        });
        factorsHtml += `</ul>`;

        factorsDisplay.innerHTML = factorsHtml;
    } catch (err) {
        alert("Failed to run AI fraud check: " + err);
    }
}

async function runContentionComparison() {
    const acc = document.getElementById("ai-contention-acc").value.trim();
    const count = document.getElementById("ai-contention-count").value;
    const btn = document.getElementById("btn-contention-run");
    const spinner = document.getElementById("ai-contention-spinner");
    const container = document.getElementById("ai-contention-results");
    const summary = document.getElementById("ai-contention-summary");
    const stdStats = document.getElementById("ai-standard-stats");
    const batchedStats = document.getElementById("ai-batched-stats");

    btn.disabled = true;
    spinner.style.display = "inline";

    try {
        const res = await apiFetch(`/api/ai/contention/batch-run?account=${encodeURIComponent(acc)}&count=${encodeURIComponent(count)}`, { method: "POST" });
        const data = await res.json();

        container.style.display = "block";
        summary.textContent = `🚀 Contention Speedup Achieved: ${data.speedupFactor}x Faster!`;

        stdStats.innerHTML = `
            Time: <strong>${data.standardProcessingTimeMs} ms</strong><br>
            Throughput: <strong>${data.standardTps} TPS</strong><br>
            Bottleneck: Row-level lock contention on hot account (${data.totalRequestsInBatch} individual roundtrips)
        `;

        batchedStats.innerHTML = `
            Time: <strong>${data.aiBatchedProcessingTimeMs} ms</strong><br>
            Throughput: <strong style="color:#15803d; font-size:1.1rem;">${data.aiBatchedTps} TPS</strong><br>
            Optimization: Collapsed into 1 atomic batch balance update of ${formatInr(data.totalBatchedAmount)}
        `;

        loadAllData();
    } catch (err) {
        alert("Failed to run contention comparison: " + err);
    } finally {
        btn.disabled = false;
        spinner.style.display = "none";
    }
}

async function runAiSqlOptimizer() {
    const tbody = document.getElementById("ai-sql-tbody");
    tbody.innerHTML = `<tr><td colspan="5" style="text-align:center;">⏳ Diagnosing SQL query plans...</td></tr>`;

    try {
        const res = await apiFetch("/api/ai/sql-optimizer/diagnose");
        const data = await res.json();

        tbody.innerHTML = "";
        data.diagnoses.forEach(diag => {
            const tr = document.createElement("tr");
            tr.innerHTML = `
                <td><strong>${escapeHtml(diag.queryTitle)}</strong></td>
                <td><span class="tag tag-success">${escapeHtml(diag.scanTypeDetected)}</span></td>
                <td><strong>${diag.estimatedScanCost}</strong></td>
                <td style="font-size:0.85rem; color:#4a3728;">${escapeHtml(diag.aiDiagnosis)}</td>
                <td style="font-size:0.85rem; color:#7a0928;"><strong>${escapeHtml(diag.recommendedAction)}</strong></td>
            `;
            tbody.appendChild(tr);
        });
    } catch (err) {
        tbody.innerHTML = `<tr><td colspan="5" style="color:red;">Error diagnosing queries: ${escapeHtml(err.message)}</td></tr>`;
    }
}

// --------------------------------------------------------
// 9. Native STOMP over WebSocket Real-Time Subscriber
// --------------------------------------------------------
function connectWebSocket() {
    disconnectWebSocket();
    const protocol = window.location.protocol === "https:" ? "wss:" : "ws:";
    const wsUrl = `${protocol}//${window.location.host}/ws`;

    try {
        stompSocket = new WebSocket(wsUrl);
        stompSocket.onopen = () => {
            const connectFrame = "CONNECT\naccept-version:1.2,1.1,1.0\nheart-beat:0,0\n\n\x00";
            stompSocket.send(connectFrame);
        };

        stompSocket.onmessage = (msg) => {
            const data = String(msg.data || "");
            if (data.startsWith("CONNECTED")) {
                document.getElementById("ws-status-text").textContent = "WS LIVE • PORT 8085";
                stompSocket.send("SUBSCRIBE\nid:sub-txns\ndestination:/topic/transactions\n\n\x00");
            } else if (data.startsWith("MESSAGE")) {
                const bodyIndex = data.indexOf("\n\n");
                if (bodyIndex !== -1) {
                    const body = data.slice(bodyIndex + 2).replace(/\x00/g, "").trim();
                    try {
                        const evt = JSON.parse(body);
                        showLiveToast(`📡 ${evt.type || "TXN"} ${evt.status}: ${evt.transactionId} (${formatInr(evt.amount)})`);
                        loadPortalOverview();
                        loadAccounts();
                        loadTransactionHistory();
                        loadAuditAndFailedLogs();
                        if (currentUser?.role === "ROLE_ADMIN") {
                            loadAdminDashboard();
                        }
                    } catch {
                        // ignore non-JSON frame
                    }
                }
            }
        };

        stompSocket.onclose = () => {
            document.getElementById("ws-status-text").textContent = "ENGINE ACTIVE (PORT 8085)";
        };
    } catch {
        // graceful fallback if WS unsupported
    }
}

function disconnectWebSocket() {
    if (wsReconnectTimer) {
        clearTimeout(wsReconnectTimer);
        wsReconnectTimer = null;
    }
    if (stompSocket) {
        try { stompSocket.close(); } catch {}
        stompSocket = null;
    }
}

function showLiveToast(message) {
    const toast = document.getElementById("live-ws-toast");
    toast.textContent = message;
    toast.classList.remove("hidden");
    setTimeout(() => toast.classList.add("hidden"), 4000);
}

// --------------------------------------------------------
// 8. ATM Kiosk Workspace & Admin ATM Controls
// --------------------------------------------------------
function generateAtmTxnId() {
    const randomHex = Math.random().toString(36).substring(2, 8).toUpperCase();
    const id = "ATM-" + Date.now().toString().slice(-4) + "-" + randomHex;
    const el = document.getElementById("atm-txn-id");
    if (el) el.value = id;
    return id;
}

function setAtmQuickAmount(val) {
    const input = document.getElementById("atm-amount-input");
    if (input) input.value = val;
}

async function loadAtmWorkspace() {
    if (!currentUser) return;
    try {
        const [cardsRes, termRes] = await Promise.all([
            apiFetch("/api/atm/cards"),
            apiFetch("/api/atm/terminals")
        ]);
        if (cardsRes.ok) {
            atmCards = await cardsRes.json();
            const cardSel = document.getElementById("atm-card-select");
            if (cardSel) {
                const prev = cardSel.value;
                cardSel.innerHTML = "";
                if (atmCards.length === 0) {
                    cardSel.add(new Option("No ATM debit cards linked to profile", ""));
                } else {
                    atmCards.forEach(c => {
                        cardSel.add(new Option(
                            `${c.maskedCardNumber} • ${c.accountId} (${formatInr(c.accountBalance)}) [${c.status}]`,
                            c.cardNumber
                        ));
                    });
                    if (prev && atmCards.some(c => c.cardNumber === prev)) {
                        cardSel.value = prev;
                    }
                }
                onAtmCardSelected();
            }
        }
        if (termRes.ok) {
            atmTerminals = await termRes.json();
            const termSel = document.getElementById("atm-terminal-select");
            if (termSel) {
                const prev = termSel.value;
                termSel.innerHTML = "";
                atmTerminals.forEach(t => {
                    termSel.add(new Option(
                        `${t.terminalId} — ${t.location} (Cash: ${formatInr(t.cashAvailable)} · ${t.status})`,
                        t.terminalId
                    ));
                });
                if (prev && atmTerminals.some(t => t.terminalId === prev)) {
                    termSel.value = prev;
                }
            }
        }
    } catch (err) {
        console.error("Failed loading ATM workspace:", err);
    }
}

function onAtmCardSelected() {
    const cardSel = document.getElementById("atm-card-select");
    const cardNum = cardSel ? cardSel.value : "";
    const card = atmCards.find(c => c.cardNumber === cardNum);
    const pill = document.getElementById("atm-card-status-pill");
    const usedEl = document.getElementById("atm-used-today");
    const remEl = document.getElementById("atm-remaining-daily");
    const fillEl = document.getElementById("atm-limit-bar-fill");

    if (!card) {
        if (pill) { pill.textContent = "NO CARD"; pill.className = "tag tag-warning"; }
        return;
    }
    if (pill) {
        pill.textContent = card.status;
        pill.className = `tag ${card.status === "ACTIVE" ? "tag-success" : "tag-danger"}`;
    }
    if (usedEl) usedEl.textContent = formatInr(card.usedToday);
    if (remEl) remEl.textContent = formatInr(card.remainingDailyLimit);
    if (fillEl) {
        const pct = card.dailyLimit > 0 ? Math.min(100, (Number(card.usedToday) / Number(card.dailyLimit)) * 100) : 0;
        fillEl.style.width = pct.toFixed(1) + "%";
    }
}

function showAtmFeedback(isSuccess, message) {
    const banner = document.getElementById("atm-feedback-banner");
    if (!banner) return;
    banner.style.display = "block";
    banner.style.background = isSuccess ? "#dcfce7" : "#fee2e2";
    banner.style.color = isSuccess ? "#166534" : "#991b1b";
    banner.innerHTML = isSuccess ? `✅ <strong>${escapeHtml(message)}</strong>` : `❌ <strong>${escapeHtml(message)}</strong>`;
}

function renderAtmReceipt(data) {
    const box = document.getElementById("atm-receipt-card");
    if (!box) return;
    const notesEntries = data.noteBreakdown ? Object.entries(data.noteBreakdown) : [];
    const notesHtml = notesEntries.length > 0
        ? `<div class="atm-notes-strip">${notesEntries.map(([denom, count]) =>
            `<span class="atm-note-chip">₹${escapeHtml(denom)} × ${count}</span>`).join("")}</div>`
        : "";

    box.innerHTML = `
        <div style="text-align:center; font-weight:800; color:var(--primary); margin-bottom:0.65rem; letter-spacing:0.05em;">
            PUNJAB NATIONAL DEMO ATM RECEIPT
        </div>
        <div class="atm-receipt-row"><span>Transaction ID</span><strong>${escapeHtml(data.transactionId)}</strong></div>
        <div class="atm-receipt-row"><span>Channel / Terminal</span><strong>${escapeHtml(data.channel)} · ${escapeHtml(data.terminalId)}</strong></div>
        <div class="atm-receipt-row"><span>Operation</span><strong>${escapeHtml(data.operation)}</strong></div>
        <div class="atm-receipt-row"><span>Card / Account</span><strong>${escapeHtml(data.maskedCardNumber)} (${escapeHtml(data.accountId)})</strong></div>
        <div class="atm-receipt-row"><span>Amount</span><strong>${formatInr(data.amount)}</strong></div>
        <div class="atm-receipt-row"><span>Available Balance</span><strong style="color:var(--success);">${formatInr(data.remainingBalance)}</strong></div>
        <div class="atm-receipt-row"><span>Remaining Daily Limit</span><strong>${formatInr(data.remainingDailyLimit)}</strong></div>
        <div class="atm-receipt-row"><span>Thread / Latency</span><span>${escapeHtml(data.threadName)} (${data.durationMs} ms)</span></div>
        ${notesHtml}
    `;
}

async function executeAtmWithdraw() {
    await submitAtmCashOperation("/api/atm/withdraw", "ATM Cash Withdrawal");
}

async function executeAtmDeposit() {
    await submitAtmCashOperation("/api/atm/deposit", "ATM Cash Deposit");
}

async function submitAtmCashOperation(endpoint, label) {
    const cardNumber = document.getElementById("atm-card-select").value;
    const terminalId = document.getElementById("atm-terminal-select").value;
    const pin = document.getElementById("atm-pin-input").value.trim();
    const transactionId = document.getElementById("atm-txn-id").value.trim() || generateAtmTxnId();
    const amount = parseFloat(document.getElementById("atm-amount-input").value || "0");

    if (!cardNumber) {
        showAtmFeedback(false, "Please select an ATM card first.");
        return;
    }

    try {
        const res = await apiFetch(endpoint, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ transactionId, cardNumber, pin, amount, terminalId })
        });
        const data = await res.json().catch(() => ({}));
        if (res.ok) {
            showAtmFeedback(true, `${label} successful: ${data.message}`);
            renderAtmReceipt(data);
            generateAtmTxnId();
        } else {
            showAtmFeedback(false, `[${data.errorCode || "ERROR"}] ${data.message || "ATM operation rejected"}`);
        }
        await loadAllData();
    } catch (err) {
        showAtmFeedback(false, "ATM terminal communication error: " + err.message);
    }
}

async function executeAtmBalance() {
    const cardNumber = document.getElementById("atm-card-select").value;
    const terminalId = document.getElementById("atm-terminal-select").value;
    const pin = document.getElementById("atm-pin-input").value.trim();

    if (!cardNumber) {
        showAtmFeedback(false, "Please select an ATM card first.");
        return;
    }

    try {
        const res = await apiFetch("/api/atm/balance-inquiry", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ cardNumber, pin, terminalId })
        });
        const data = await res.json().catch(() => ({}));
        if (res.ok) {
            showAtmFeedback(true, `Available Balance: ${formatInr(data.remainingBalance)} (Daily Left: ${formatInr(data.remainingDailyLimit)})`);
            renderAtmReceipt(data);
        } else {
            showAtmFeedback(false, `[${data.errorCode || "ERROR"}] ${data.message || "Balance inquiry failed"}`);
        }
        await loadAllData();
    } catch (err) {
        showAtmFeedback(false, "ATM inquiry failed: " + err.message);
    }
}

function toggleAtmPinChangeBox() {
    const box = document.getElementById("atm-pin-change-box");
    if (box) {
        box.style.display = box.style.display === "none" ? "block" : "none";
    }
}

async function submitAtmPinChange() {
    const cardNumber = document.getElementById("atm-card-select").value;
    const oldPin = document.getElementById("atm-pin-input").value.trim();
    const newPin = document.getElementById("atm-new-pin-input").value.trim();
    if (!cardNumber) {
        showAtmFeedback(false, "Please select an ATM card first.");
        return;
    }
    try {
        const res = await apiFetch("/api/atm/pin-change", {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ cardNumber, oldPin, newPin })
        });
        const data = await res.json().catch(() => ({}));
        if (res.ok) {
            showAtmFeedback(true, data.message || "ATM PIN updated.");
            document.getElementById("atm-pin-input").value = newPin;
            document.getElementById("atm-new-pin-input").value = "";
            toggleAtmPinChangeBox();
        } else {
            showAtmFeedback(false, `[${data.errorCode || "ERROR"}] ${data.message || "PIN update rejected"}`);
        }
        await loadAllData();
    } catch (err) {
        showAtmFeedback(false, "PIN change request failed: " + err.message);
    }
}

async function adminUnblockAtmCard(cardId) {
    try {
        const res = await apiFetch(`/api/admin/atm/cards/${encodeURIComponent(cardId)}/unblock`, { method: "POST" });
        if (res.ok) {
            await loadAllData();
        }
    } catch (err) {
        alert("Failed unblocking ATM card: " + err.message);
    }
}

async function adminRefillAtmTerminal(terminalId) {
    try {
        const res = await apiFetch(`/api/admin/atm/terminals/${encodeURIComponent(terminalId)}/refill`, {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ amount: 100000 })
        });
        if (res.ok) {
            await loadAllData();
        }
    } catch (err) {
        alert("Failed refilling ATM terminal: " + err.message);
    }
}
