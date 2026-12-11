"""Run a normal JDK or an Android-compatible JDK through Android's loader."""
import os,pathlib,shutil,subprocess
def java_command(java=None):
 path=pathlib.Path(java or os.environ.get('UNTIL_JAVA') or shutil.which('java') or '')
 if not path.is_file():raise RuntimeError('A working JDK 17+ is required; set UNTIL_JAVA to its bin/java')
 env=os.environ.copy();command=[str(path)]
 if pathlib.Path('/system/bin/linker64').is_file():
  command=['/system/bin/linker64',str(path)]
  env['LD_LIBRARY_PATH']=str(path.parents[3])+':'+env.get('LD_LIBRARY_PATH','')
 return command,env
def run_java(args,java=None,**kwargs):
 command,env=java_command(java)
 return subprocess.run(command+list(map(str,args)),env=env,check=True,**kwargs)
