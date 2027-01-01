// a video without sound is still decoded and downloaded behind another tab or app. it stops until the page is seen again,
// as in chrome. a live stream can be somebody's call, so those are left alone
{
    const silent = m => m.muted || m.volume === 0 || (m.readyState > 0 && m.mozHasAudio === false);
    let stopped = [];
    // on window, so it comes after the page's own listeners and a video the page stops by itself isn't started again
    window.addEventListener('visibilitychange', () => {
        if (!document.hidden) {
            for (const v of stopped) { if (v.isConnected) { v.play().catch(() => {}); } }
            stopped = [];
            return;
        }
        const on = Array.from(document.querySelectorAll('audio, video')).filter(m => !m.paused);
        // some players keep the picture and the sound in two elements, and stop one with the other
        if (!on.every(silent)) { return; }
        stopped = on.filter(m => m instanceof HTMLVideoElement && !m.srcObject);
        for (const v of stopped) { v.pause(); }
    });
}
