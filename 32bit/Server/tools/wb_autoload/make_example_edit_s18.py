# Make a hand-edited copy of the s18 tile XML equivalent to the WbAutoLoad edit (windmill guid 101 +6/0/+4, hay pile added
# as guid 10001), to test wb_lvlpatch independent of the editor.
import re, sys
src, dst = sys.argv[1], sys.argv[2]
t = open(src, encoding="utf-8").read()
i = t.index('<SFInteger Value="101"/>')
j = t.index("<SFVector3", i)
k = t.index("/>", j)
t = t[:j] + '<SFVector3 X="2706.0127" Y="252.04543" Z="-1642.9604"' + t[k:]
block = '''  <SFWorldMeshObject>
    <Guid>
      <SFInteger Value="10001"/>
    </Guid>
    <ResourceType>
      <SFInteger Value="5"/>
    </ResourceType>
    <Visible>
      <SFBool Value="TRUE"/>
    </Visible>
    <Position>
      <SFVector3 X="2708.0" Y="252.1" Z="-1640.0"/>
    </Position>
    <Rotation>
      <SFVector3 X="0.0" Y="0.5" Z="0.0"/>
    </Rotation>
    <Scale>
      <SFFloat Value="1.0"/>
    </Scale>
    <DescriptionFilename>
      <SFString Value="prop/all/all_hay_pile001.xml"/>
    </DescriptionFilename>
    <ShadowShader>
      <SFBool Value="FALSE"/>
    </ShadowShader>
  </SFWorldMeshObject>
'''
t = t.replace("</SFObjectSpace>", block + "</SFObjectSpace>")
open(dst, "w", encoding="utf-8").write(t)
print("wrote", dst)
