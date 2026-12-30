/* Offline Android adapter of the dsh-pet Live2D vendor contract (Apache-2.0). */
let app, model, phase = false;
window.goPhase = working => { phase = working; if (model) play(working ? 'Working' : 'Idle'); };
function play(group) {
  const groups = model.internalModel.settings.motions || {};
  const chosen = groups[group] ? group : groups.Idle ? 'Idle' : Object.keys(groups)[0];
  if (chosen) model.motion(chosen).catch(() => {});
}
window.goTap = () => { if(model) { play('TapBody'); model.expression(); } };
(async () => {
  try {
    if (!window.Live2DCubismCore) throw new Error('请先在宠物设置中导入 Cubism Core');
    GoLive2D.extensions.add(GoLive2D.Live2DPlugin);
    GoLive2D.configureCubismSDK({ memorySizeMB: 32 });
    app = new GoLive2D.Application();
    await app.init({ width:innerWidth, height:innerHeight, backgroundAlpha:0, preference:'webgl', autoStart:true });
    document.body.appendChild(app.canvas);
    const config = await (await fetch('/model-path.json')).json();
    model = await GoLive2D.Live2DModel.from(config.url, { autoInteract:false });
    const w=model.width, h=model.height;
    function fit() { app.renderer.resize(innerWidth,innerHeight); model.anchor.set(.5,.5); model.scale.set(Math.min(innerWidth/w,innerHeight/h)*.92); model.position.set(innerWidth/2,innerHeight/2); }
    fit(); window.addEventListener('resize',fit);
    app.stage.addChild(model); model.automator.autoUpdate=true;
    model.on('motionFinish',()=>play(phase ? 'Working' : 'Idle'));
    window.goPhase(phase); document.getElementById('error').remove();
  } catch(e) { document.getElementById('error').textContent='Live2D 加载失败：'+e.message; }
})();
window.addEventListener('pagehide',()=>{ if(model)model.destroy({children:true}); if(app)app.destroy({removeView:true}); });
